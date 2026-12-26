package Vystorm.vystorm_core.web.internal.sites;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Website command templates and the queue for offline players ({@code web/site-commands.yml}, owner-only, written
 * atomically). A site runs nothing until its admin adds a template; {@code enabled: false} blocks all of its commands.
 * Thread-safe (synchronized). Internal.
 */
public final class SiteCommandStore {
    /** A released command: its name, its template and whether it waits for an offline player. */
    public record Template(String name, String template, boolean queue) { }

    /** A command waiting for a player to join: rendered at join with the player's name then (review fix). */
    public record Queued(String site, String command, java.util.Map<String, String> values) { }

    /** Used request ids are remembered this long and at most this many per site. */
    static final long USED_SECONDS = 30L * 24 * 3600;
    static final int USED_MAX = 5000;

    private final Path file;
    private final YamlConfiguration yaml;
    /** Runs the writes of {@link #drain}; the server never waits for the disk at join (review fix). */
    private final java.util.concurrent.Executor writer;
    private final Object writeLock = new Object();
    /** Each snapshot gets the next number; an older snapshot never overwrites a newer one on disk. */
    private long snapshots;
    private long written;
    private long pendingSeq;
    private String pending;

    public SiteCommandStore(Path file) {
        this(file, Runnable::run);
    }

    /** {@code writer} runs the deferred file writes (Core: one after another, off the server thread). */
    public SiteCommandStore(Path file, java.util.concurrent.Executor writer) {
        this.file = file;
        this.writer = writer == null ? Runnable::run : writer;
        this.yaml = Files.isRegularFile(file) ? YamlConfiguration.loadConfiguration(file.toFile()) : new YamlConfiguration();
    }

    public synchronized void add(String site, String name, String template) {
        String n = key(name);
        if (!SiteCommandTemplate.validName(n)) throw new IllegalArgumentException("command names use a-z, 0-9, _ and -, at most 32");
        yaml.set("sites." + key(site) + ".commands." + n + ".template", SiteCommandTemplate.validate(template));
        save();
    }

    public synchronized boolean remove(String site, String name) {
        String path = "sites." + key(site) + ".commands." + key(name);
        if (!yaml.contains(path)) return false;
        yaml.set(path, null);
        save();
        return true;
    }

    public synchronized boolean queue(String site, String name, boolean queue) {
        String path = "sites." + key(site) + ".commands." + key(name);
        if (!yaml.contains(path)) return false;
        yaml.set(path + ".queue", queue);
        save();
        return true;
    }

    public synchronized Optional<Template> get(String site, String name) {
        ConfigurationSection c = yaml.getConfigurationSection("sites." + key(site) + ".commands." + key(name));
        return c == null ? Optional.empty() : Optional.of(new Template(key(name), c.getString("template", ""), c.getBoolean("queue", false)));
    }

    public synchronized List<Template> list(String site) {
        ConfigurationSection c = yaml.getConfigurationSection("sites." + key(site) + ".commands");
        List<Template> out = new ArrayList<>();
        if (c != null) for (String name : c.getKeys(false)) get(site, name).ifPresent(out::add);
        return out;
    }

    /** Whether the site may run commands: switched on and at least one template released. */
    public synchronized boolean enabled(String site) {
        return yaml.getBoolean("sites." + key(site) + ".enabled", true) && !list(site).isEmpty();
    }

    public synchronized void setEnabled(String site, boolean enabled) {
        yaml.set("sites." + key(site) + ".enabled", enabled);
        save();
    }

    /** Drops everything of a removed site: templates, used ids and commands still waiting. */
    public synchronized void forget(String site) {
        String s = key(site);
        yaml.set("sites." + s, null);
        yaml.set("used." + s, null);
        ConfigurationSection queue = yaml.getConfigurationSection("queue");
        if (queue != null) for (String player : queue.getKeys(false)) {
            List<Queued> kept = new ArrayList<>(queued(UUID.fromString(player)));
            kept.removeIf(q -> q.site().equals(s));
            setQueued(UUID.fromString(player), kept);
        }
        save();
    }

    public synchronized void enqueue(UUID player, String site, String command, java.util.Map<String, String> values) {
        List<Queued> list = new ArrayList<>(queued(player));
        list.add(new Queued(key(site), key(command), new java.util.TreeMap<>(values)));
        setQueued(player, list);
        save();
    }

    /** The commands waiting for this player (not removed). */
    public synchronized List<Queued> queued(UUID player) {
        List<Queued> out = new ArrayList<>();
        for (var m : yaml.getMapList("queue." + player)) {
            Object site = m.get("site"), command = m.get("command"), values = m.get("values");
            java.util.Map<String, String> v = new java.util.TreeMap<>();
            if (values instanceof java.util.Map<?, ?> map) map.forEach((k, val) -> v.put(String.valueOf(k), String.valueOf(val)));
            if (site != null && command != null) out.add(new Queued(site.toString(), command.toString(), v));
        }
        return out;
    }

    /**
     * Takes the commands of this player that are due out of the queue in one step and stores the shortened queue
     * before the caller runs them (review fix): a command queued meanwhile stays, and a command that fails while it
     * runs is never run again. Commands that are not due stay queued. The file is written by the writer, not here.
     */
    public synchronized List<Queued> drain(UUID player, java.util.function.Predicate<Queued> due) {
        List<Queued> all = queued(player);
        if (all.isEmpty()) return List.of();
        List<Queued> out = new ArrayList<>(), kept = new ArrayList<>();
        for (Queued q : all) (due.test(q) ? out : kept).add(q);
        if (out.isEmpty()) return List.of();
        setQueued(player, kept);
        saveLater();
        return out;
    }

    /** Writes a snapshot the writer has not written yet (Core: on disable). */
    public void flush() {
        long seq;
        String text;
        synchronized (this) {
            seq = pendingSeq;
            text = pending;
        }
        if (text != null) {
            try { write(seq, text); }
            catch (IOException e) { java.util.logging.Logger.getLogger("vystorm_core").warning("Cannot write " + file + ": " + e.getMessage()); }
        }
    }

    private void setQueued(UUID player, List<Queued> list) {
        if (list.isEmpty()) { yaml.set("queue." + player, null); return; }
        List<java.util.Map<String, Object>> raw = new ArrayList<>();
        for (Queued q : list) {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("site", q.site());
            m.put("command", q.command());
            m.put("values", new java.util.LinkedHashMap<>(q.values()));
            raw.add(m);
        }
        yaml.set("queue." + player, raw);
    }

    /** The status a request id already got ("done" or "queued"), if it ran within the last 30 days. */
    public synchronized Optional<String> usedStatus(String site, String id) {
        String v = yaml.getString("used." + key(site) + "." + id);
        return v == null ? Optional.empty() : Optional.of(v.substring(0, Math.max(0, v.indexOf('@'))));
    }

    /** Remembers that this request id ran (review fix: retries after a restart or a timeout never run twice). */
    public synchronized void markUsed(String site, String id, String status, long now) {
        String base = "used." + key(site);
        yaml.set(base + "." + id, status + "@" + now);
        ConfigurationSection used = yaml.getConfigurationSection(base);
        if (used != null) {
            List<java.util.Map.Entry<String, Long>> all = new ArrayList<>();
            for (String k : used.getKeys(false)) {
                String v = used.getString(k, "");
                long at;
                try { at = Long.parseLong(v.substring(v.indexOf('@') + 1)); } catch (RuntimeException e) { at = 0; }
                if (at < now - USED_SECONDS) used.set(k, null);
                else all.add(java.util.Map.entry(k, at));
            }
            if (all.size() > USED_MAX) {
                all.sort(java.util.Map.Entry.comparingByValue());
                for (int i = 0; i < all.size() - USED_MAX; i++) used.set(all.get(i).getKey(), null);
            }
        }
        save();
    }

    private static String key(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    /** Writes now (caller holds the lock). */
    private void save() {
        long seq = ++snapshots;
        try {
            write(seq, yaml.saveToString());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    /** Takes the snapshot now (caller holds the lock) and lets the writer put it on disk. */
    private void saveLater() {
        long seq = ++snapshots;
        String text = yaml.saveToString();
        pendingSeq = seq;
        pending = text;
        writer.execute(() -> {
            try { write(seq, text); }
            catch (IOException | RuntimeException e) { java.util.logging.Logger.getLogger("vystorm_core").warning("Cannot write " + file + ": " + e.getMessage()); }
        });
    }

    private void write(long seq, String text) throws IOException {
        synchronized (writeLock) {
            if (seq <= written) return;
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, "", StandardCharsets.UTF_8);
            ownerOnly(tmp);
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            ownerOnly(file);
            written = seq;
        }
    }

    private static void ownerOnly(Path path) throws IOException {
        if (Files.getFileStore(path).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
    }
}
