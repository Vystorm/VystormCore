package Vystorm.vystorm_core.pack.internal;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The admin's answers to "merge this other server pack into the Vystorm pack?" (0.74.0, owner rule: when several
 * plugins work on resource packs, the admin is asked). Pure, no Bukkit; the file is read and written by the caller.
 *
 * <p>Each answer belongs to a source key ({@code server.properties}, {@code push:<pack id>}, {@code plugin:<name>}) and
 * to that source's <b>identity</b>: where the pack comes from, not its version. An answer counts while the identity
 * stays the same, so a pack that is only updated (new hash, a hash in its file name, a new query string) keeps its
 * answer, and a pack served from another host or another file path is asked about again.
 *
 * <p>Thread-safe.
 */
public final class PackQuestions {
    /** {@code resource-pack.yml merge.policy}. */
    public enum Policy {
        /** Ask the admin once per pack (default). */
        ASK,
        /** Merge every pack Core finds, no questions. */
        MERGE,
        /** Merge nothing Core finds by itself, no questions ({@code merge.sources} entries are still merged). */
        LEAVE;

        /** The policy for a config value; unknown values are ASK (the safe one) and reported by the caller. */
        public static Policy of(String value) {
            if (value == null) return ASK;
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "merge" -> MERGE;
                case "leave" -> LEAVE;
                default -> ASK;
            };
        }

        public static boolean known(String value) {
            if (value == null) return false;
            String v = value.trim().toLowerCase(Locale.ROOT);
            return v.equals("ask") || v.equals("merge") || v.equals("leave");
        }
    }

    /** What the admin answered. */
    public enum Answer { MERGE, LEAVE }

    /** What Core does with a source now. */
    public enum Decision { MERGE, LEAVE, PENDING }

    /** One stored answer. {@code by} is the admin's name or {@code CONSOLE}, {@code at} an ISO date. */
    public record Stored(String key, Answer answer, String identity, String by, String at) {}

    private final Map<String, Stored> answers = new ConcurrentHashMap<>();

    /**
     * Where a source comes from, independent of its version: for files the path; for URLs scheme, host, port and path
     * without query and fragment, with every run of 16 or more hex digits (a hash or version in the file name) replaced
     * by {@code *}. A pushed pack's id is part of its key already.
     */
    public static String identity(PackSources.Source s) {
        if (s.file != null) return "file:" + s.file.toString().replace('\\', '/');
        return urlIdentity(s.url);
    }

    static String urlIdentity(String url) {
        if (url == null || url.isBlank()) return "-";
        String u = url.trim();
        try {
            URI uri = URI.create(u);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port == -1) port = scheme.equals("https") ? 443 : scheme.equals("http") ? 80 : -1;
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            return scheme + "://" + host + (port == -1 ? "" : ":" + port) + hashless(path);
        } catch (IllegalArgumentException broken) {
            int q = u.indexOf('?');
            return hashless(q < 0 ? u : u.substring(0, q));
        }
    }

    private static String hashless(String path) { return path.replaceAll("(?i)[0-9a-f]{16,}", "*"); }

    /**
     * The decision for one source. Order: a source the settings switch off or exclude is LEAVE; a per-player pack is
     * LEAVE (never merged); {@code merge.sources} entries are MERGE (the owner listed them himself); then the policy
     * MERGE or LEAVE; with ASK the stored answer if its identity still matches, otherwise PENDING.
     */
    public Decision decision(PackSources.Source s, PackSources.MergeSettings settings) {
        if (!settings.allows(s)) return Decision.LEAVE;
        if (s.status == PackSources.Status.PER_PLAYER) return Decision.LEAVE;
        if (s.kind == PackSources.Kind.OWNER) return Decision.MERGE;
        if (settings.policy() == Policy.MERGE) return Decision.MERGE;
        if (settings.policy() == Policy.LEAVE) return Decision.LEAVE;
        Stored a = answers.get(s.key);
        if (a == null || !a.identity().equals(identity(s))) return Decision.PENDING;
        return a.answer() == Answer.MERGE ? Decision.MERGE : Decision.LEAVE;
    }

    /** The stored answer for a key (also one whose identity no longer matches), or null. */
    public Stored stored(String key) { return answers.get(key); }

    /** True when an answer exists for this key but for another identity: the pack now comes from somewhere else. */
    public boolean moved(PackSources.Source s) {
        Stored a = answers.get(s.key);
        return a != null && !a.identity().equals(identity(s));
    }

    /** Records an answer for the source's current identity and returns it. */
    public Stored answer(PackSources.Source s, Answer answer, String by, String at) {
        Stored st = new Stored(s.key, answer, identity(s), by == null ? "" : by, at == null ? "" : at);
        answers.put(s.key, st);
        return st;
    }

    /** All answers, sorted by key, as plain maps for the answers file. */
    public List<Map<String, Object>> toList() {
        List<Map<String, Object>> out = new ArrayList<>();
        answers.values().stream().sorted(java.util.Comparator.comparing(Stored::key)).forEach(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", a.key());
            m.put("answer", a.answer().name().toLowerCase(Locale.ROOT));
            m.put("identity", a.identity());
            m.put("by", a.by());
            m.put("at", a.at());
            out.add(m);
        });
        return out;
    }

    /** Replaces the answers by the entries of the answers file; broken entries are skipped and named in the result. */
    public List<String> load(List<? extends Map<?, ?>> entries) {
        answers.clear();
        List<String> skipped = new ArrayList<>();
        if (entries == null) return skipped;
        for (Map<?, ?> m : entries) {
            Object key = m.get("key"), answer = m.get("answer"), identity = m.get("identity");
            if (key == null || answer == null || identity == null) { skipped.add(String.valueOf(m)); continue; }
            Answer a;
            String v = answer.toString().trim().toLowerCase(Locale.ROOT);
            if (v.equals("merge")) a = Answer.MERGE;
            else if (v.equals("leave")) a = Answer.LEAVE;
            else { skipped.add(String.valueOf(m)); continue; }
            answers.put(key.toString(), new Stored(key.toString(), a, identity.toString(),
                    m.get("by") == null ? "" : m.get("by").toString(), m.get("at") == null ? "" : m.get("at").toString()));
        }
        return skipped;
    }

    public void clear() { answers.clear(); }

    // ------------------------------------------------------------------ conflicts shown before the admin decides

    /**
     * What merging one pack would do to files that also exist elsewhere, read from a trial merge's report:
     * {@code vystormWins} files the Vystorm pack keeps (its own, protected or on top), {@code otherWins} files of
     * another merged pack this one would lose to, {@code thisWins} files this pack would take over from another merged
     * pack, {@code joined} JSON files combined, and the first few paths with the winner.
     */
    public record Conflicts(int vystormWins, int otherWins, int thisWins, int joined, List<String> first, int total) {
        public static final Conflicts NONE = new Conflicts(0, 0, 0, 0, List.of(), 0);
    }

    /** The conflicts of {@code key} in a trial merge (layers: the packs already merged plus this one). */
    public static Conflicts conflicts(String key, PackMerger.Merged trial, int firstCount) {
        int vystorm = 0, other = 0, self = 0, joined = 0, total = 0;
        List<String> first = new ArrayList<>();
        for (PackMerger.Line l : trial.report()) {
            boolean lost = l.losers().contains(key);
            boolean won = l.winner().equals(key);
            boolean inJoin = l.outcome() == PackMerger.Outcome.MERGED && List.of(l.winner().split(" \\+ ")).contains(key);
            if (!lost && !won && !inJoin) continue;
            String who;
            switch (l.outcome()) {
                case MERGED -> { joined++; who = "joined"; }
                case PROTECTED -> { vystorm++; who = PackMerger.CORE; }
                case REPLACED -> {
                    if (won) { self++; who = key; }
                    else if (l.winner().equals(PackMerger.CORE)) { vystorm++; who = PackMerger.CORE; }
                    else { other++; who = l.winner(); }
                }
                default -> { continue; }
            }
            total++;
            if (first.size() < firstCount) first.add(l.path() + " -> " + who);
        }
        return new Conflicts(vystorm, other, self, joined, List.copyOf(first), total);
    }
}
