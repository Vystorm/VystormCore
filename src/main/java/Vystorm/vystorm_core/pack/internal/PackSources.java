package Vystorm.vystorm_core.pack.internal;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The foreign resource packs Core found by itself (0.74.0, "Selbstabfrage"), for {@code /vadmin pack sources} and the
 * merge: the {@code server.properties} pack, packs other plugins push to players (seen by Core's packet watch), packs
 * the owner lists in {@code resource-pack.yml merge.sources}, and the generated zips of known pack plugins on disk.
 * Thread-safe; discovery calls come from the server thread and the Netty threads, fetches from virtual threads.
 */
public final class PackSources {
    public enum Kind { SERVER_PROPERTIES, PUSHED, OWNER, PLUGIN_OUTPUT }

    /** SEEN = known, not fetched (merge off or not yet); READY = fetched and readable; MERGED = in Core's pack. */
    public enum Status { SEEN, FETCHING, READY, MERGED, NOT_MERGEABLE, PER_PLAYER, EXCLUDED }

    /** Generated pack zips of well-known pack plugins, relative to the plugins folder (from their documentation). */
    public static final Map<String, String> PLUGIN_OUTPUTS = Map.of(
            "ItemsAdder", "ItemsAdder/output/generated.zip",
            "Oraxen", "Oraxen/pack/pack.zip",
            "Nexo", "Nexo/pack/pack.zip",
            "ModelEngine", "ModelEngine/resource pack.zip");

    public static final class Source {
        public final String key;
        public final Kind kind;
        public volatile String url;
        public volatile Path file;
        public volatile String announcedSha1;
        public volatile boolean required;
        public volatile Status status = Status.SEEN;
        public volatile String note = "";
        /** SHA-1 of the bytes read, the zip itself (kept compressed; unpacked at build), and its size. */
        public volatile String sha1;
        public volatile byte[] zip;
        /** 0.74.0: same-path files with the Vystorm pack and the merged packs, from a trial merge (null = not known yet). */
        public volatile PackQuestions.Conflicts conflicts;
        /** What each online player was last sent for a pushed pack (url|hash): different values at once = per player. */
        final Map<UUID, String> perPlayer = new ConcurrentHashMap<>();

        Source(String key, Kind kind) { this.key = key; this.kind = kind; }

        public String label() { return file != null ? file.toString() : url == null ? "-" : url; }
        public long size() { byte[] z = zip; return z == null ? 0 : z.length; }
    }

    /**
     * {@code resource-pack.yml merge.*}. {@code policy} (0.74.0, replaces the unreleased {@code merge.enabled}): ASK =
     * the admin decides per pack (default), MERGE = every pack, LEAVE = none Core found by itself.
     */
    public record MergeSettings(PackQuestions.Policy policy, boolean fromServerProperties, boolean fromPushed, boolean fromPluginOutputs,
                                List<String> sources, Set<String> exclude, List<String> order, long maxBytes, Set<String> allowHosts) {
        public static final MergeSettings OFF = new MergeSettings(PackQuestions.Policy.ASK, true, true, true, List.of(), Set.of(), List.of(), 100L << 20, Set.of());

        /** {@code enabled} true = policy MERGE (no questions), false = ASK. */
        public MergeSettings(boolean enabled, boolean fromServerProperties, boolean fromPushed, boolean fromPluginOutputs,
                             List<String> sources, Set<String> exclude, List<String> order, long maxBytes, Set<String> allowHosts) {
            this(enabled ? PackQuestions.Policy.MERGE : PackQuestions.Policy.ASK, fromServerProperties, fromPushed, fromPluginOutputs, sources, exclude, order, maxBytes, allowHosts);
        }

        /** True for policy MERGE: every pack is merged without a question. */
        public boolean enabled() { return policy == PackQuestions.Policy.MERGE; }

        /** Whether this source may be fetched and merged by these settings (the switch {@code enabled} aside). */
        public boolean allows(Source s) {
            if (exclude.contains(s.key)) return false;
            return switch (s.kind) {
                case SERVER_PROPERTIES -> fromServerProperties;
                case PUSHED -> fromPushed;
                case PLUGIN_OUTPUT -> fromPluginOutputs;
                case OWNER -> true;
            };
        }
    }

    private final Map<String, Source> sources = new LinkedHashMap<>();

    public synchronized List<Source> list() { return List.copyOf(sources.values()); }

    public synchronized Source get(String key) { return sources.get(key); }

    /** Forgets every source (Core disabled). */
    public synchronized void clear() { sources.clear(); }

    private synchronized Source upsert(String key, Kind kind) { return sources.computeIfAbsent(key, k -> new Source(k, kind)); }

    /** The {@code server.properties} pack; true when it is new or its URL/hash changed. */
    public boolean serverProperties(String url, String sha1, boolean required) {
        if (url == null || url.isBlank()) return false;
        Source s = upsert("server.properties", Kind.SERVER_PROPERTIES);
        return update(s, url.trim(), sha1, required);
    }

    /**
     * A push another plugin sent to a player. True when Core should (re)fetch: a new source or a changed URL/hash that
     * every online player gets. A pack with different URLs/hashes for different players at the same time becomes
     * {@link Status#PER_PLAYER} for this server run and is never merged.
     */
    public boolean pushed(UUID player, UUID id, String url, String sha1, boolean required) {
        if (url == null || url.isBlank()) return false;
        Source s = upsert("push:" + id, Kind.PUSHED);
        String value = url.trim() + "|" + (sha1 == null ? "" : sha1.trim().toLowerCase(Locale.ROOT));
        s.perPlayer.put(player, value);
        if (s.status == Status.PER_PLAYER) return false;
        if (new HashSet<>(s.perPlayer.values()).size() > 1) {
            s.status = Status.PER_PLAYER;
            s.note = "different packs for different players under one id; per-player packs are never merged";
            s.zip = null;
            return false;
        }
        return update(s, url.trim(), sha1, required);
    }

    /** A player left: forget what they were sent (per-player detection only looks at players online together). */
    public void quit(UUID player) { for (Source s : list()) s.perPlayer.remove(player); }

    /** An entry of {@code merge.sources}: an http(s) URL or a file path relative to the server folder. */
    public boolean owner(String spec, Path serverDir) {
        String v = spec == null ? "" : spec.trim();
        if (v.isEmpty()) return false;
        Source s = upsert("owner:" + v, Kind.OWNER);
        if (v.toLowerCase(Locale.ROOT).startsWith("http://") || v.toLowerCase(Locale.ROOT).startsWith("https://")) return update(s, v, null, false);
        Path p = serverDir.resolve(v.startsWith("file:") ? v.substring(5) : v).normalize();
        boolean changed = s.file == null || !s.file.equals(p);
        s.file = p;
        return changed;
    }

    /** A known pack plugin's generated zip; only called for plugins that are installed. */
    public boolean pluginOutput(String plugin, Path pluginsDir) {
        String rel = PLUGIN_OUTPUTS.get(plugin);
        if (rel == null) return false;
        Source s = upsert("plugin:" + plugin, Kind.PLUGIN_OUTPUT);
        Path p = pluginsDir.resolve(rel);
        boolean changed = s.file == null || !s.file.equals(p);
        s.file = p;
        return changed;
    }

    private static boolean update(Source s, String url, String sha1, boolean required) {
        String hash = sha1 == null ? "" : sha1.trim().toLowerCase(Locale.ROOT);
        boolean changed = !url.equals(s.url) || !hash.equals(s.announcedSha1 == null ? "" : s.announcedSha1);
        s.url = url;
        s.announcedSha1 = hash;
        s.required = required;
        if (changed && s.status != Status.PER_PLAYER) { s.status = Status.SEEN; s.zip = null; s.sha1 = null; s.conflicts = null; }
        return changed;
    }

    /**
     * Fetches and checks one source (worker thread): READY with the zip kept, or NOT_MERGEABLE with the reason. A
     * source the settings exclude becomes EXCLUDED.
     */
    public static void fetch(Source s, PackFetcher fetcher, MergeSettings settings) {
        if (s.status == Status.PER_PLAYER) return;
        if (!settings.allows(s)) { s.status = Status.EXCLUDED; s.note = "switched off in resource-pack.yml merge"; return; }
        s.status = Status.FETCHING;
        s.conflicts = null;
        PackFetcher.Fetched f = s.file != null ? fetcher.file(s.file) : fetcher.fetch(s.url, s.announcedSha1);
        if (!f.ok()) { s.status = Status.NOT_MERGEABLE; s.note = f.failure() + "; it stays a separate pack"; s.zip = null; return; }
        PackZip.Read read = PackZip.read(f.bytes(), PackZip.Caps.forDownload(settings.maxBytes()));
        if (!read.ok()) { s.status = Status.NOT_MERGEABLE; s.note = read.refused() + "; it stays a separate pack"; s.zip = null; return; }
        s.zip = f.bytes();
        s.sha1 = f.sha1();
        s.status = Status.READY;
        s.note = read.files().size() + " files" + (f.fromCache() ? " (from cache)" : "") + (read.skipped().isEmpty() ? "" : ", " + read.skipped().size() + " entries skipped");
    }

    /**
     * The layers for a build, lowest first: {@code merge.order} keys first in that order, then the rest in discovery
     * order; only READY/MERGED sources the settings allow; a zip with the same SHA-1 as an earlier one (a plugin's
     * output that is also pushed) is used once.
     */
    public List<PackMerger.Layer> layers(MergeSettings settings) { return layers(settings, s -> true); }

    /** As {@link #layers(MergeSettings)}, only sources {@code merging} accepts (0.74.0: the admin's answer). */
    public List<PackMerger.Layer> layers(MergeSettings settings, java.util.function.Predicate<Source> merging) {
        List<Source> all = new ArrayList<>(list());
        all.removeIf(s -> !merging.test(s));
        List<Source> ordered = new ArrayList<>();
        for (String key : settings.order()) for (Source s : all) if (s.key.equals(key) && !ordered.contains(s)) ordered.add(s);
        for (Source s : all) if (!ordered.contains(s)) ordered.add(s);
        List<PackMerger.Layer> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Source s : ordered) {
            if ((s.status != Status.READY && s.status != Status.MERGED) || !settings.allows(s)) continue;
            byte[] zip = s.zip;
            if (zip == null || (s.sha1 != null && !seen.add(s.sha1))) continue;
            PackZip.Read read = PackZip.read(zip, PackZip.Caps.forDownload(settings.maxBytes()));
            if (!read.ok()) { s.status = Status.NOT_MERGEABLE; s.note = read.refused(); continue; }
            out.add(new PackMerger.Layer(s.key, s.label(), read.files()));
        }
        return out;
    }

    /** After a build: READY sources that went into the pack become MERGED, MERGED ones left out go back to READY. */
    public void markMerged(Set<String> keys) {
        for (Source s : list()) {
            if (keys.contains(s.key) && (s.status == Status.READY || s.status == Status.MERGED)) s.status = Status.MERGED;
            else if (s.status == Status.MERGED) s.status = Status.READY;
        }
    }
}
