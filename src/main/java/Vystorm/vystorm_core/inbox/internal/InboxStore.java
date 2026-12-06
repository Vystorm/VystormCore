package Vystorm.vystorm_core.inbox.internal;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Inbox messages per player in {@code plugins/vystorm_core/inbox/<uuid>.yml}. Each file is read on first use and kept
 * in memory; every change writes it atomically. Messages older than {@code maxAgeDays} (0 = no limit) are dropped,
 * and at most {@code maxPerPlayer} are kept (oldest read first, then oldest unread). A file that cannot be read is moved aside and that
 * player's inbox is not saved until the next restart. Thread-safe. Not public API.
 */
public final class InboxStore {
    public static final int MAX_TEXT = 500;
    public static final int MAX_ARGS = 12;
    static final long DAY = 24L * 60 * 60 * 1000;

    /**
     * One message: either {@code namespace}+{@code key}+{@code args} (rendered on reading) or a plain {@code text}
     * ({@code key} empty). {@code source} is the sending plugin's name.
     */
    public record Message(long id, long time, String source, String namespace, String key, List<String> args, String text, boolean read) {
        public Message {
            source = source == null ? "?" : source;
            namespace = namespace == null ? "" : namespace;
            key = key == null ? "" : key;
            args = args == null ? List.of() : List.copyOf(args);
            text = text == null ? "" : text;
        }
        Message asRead() { return read ? this : new Message(id, time, source, namespace, key, args, text, true); }
        boolean plain() { return key.isEmpty(); }
    }

    private final Path folder;
    private final Map<UUID, List<Message>> boxes = new HashMap<>();
    private final Set<UUID> dirty = new HashSet<>();
    private final Set<UUID> broken = new HashSet<>();

    private record Pending(String generation, List<Message> messages, int limit, int days) {}
    record Delivery(UUID player, Message message) {}
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, String> spooled = new HashMap<>();
    private final Map<UUID, String> receipts = new HashMap<>();
    private final List<Delivery> recovered = new ArrayList<>();

    public InboxStore(Path folder) {
        this.folder = folder;
        Path queue = folder.resolve("retry");
        if (!Files.isDirectory(queue)) return;
        try (var files = Files.newDirectoryStream(queue, "*.yml")) {
            for (Path path : files) {
                try {
                    String name = path.getFileName().toString();
                    UUID id = UUID.fromString(name.substring(0, name.length() - 4));
                    var yaml = new YamlConfiguration();
                    yaml.load(path.toFile());
                    var messages = readMessages(yaml, path);
                    String generation = UUID.fromString(yaml.getString("generation", "")).toString();
                    spooled.put(id, generation);
                    pending.put(id, new Pending(generation, messages, yaml.getInt("limit", 50), yaml.getInt("days", 30)));
                } catch (Exception failure) { DebugMessages.high("[Inbox] Cannot load retry file " + path + ": " + failure); }
            }
        } catch (IOException failure) { DebugMessages.high("[Inbox] Cannot read retry directory: " + failure); }
    }

    /** Adds a message and saves; returns it. */
    public synchronized Message add(UUID player, long now, String source, String namespace, String key, List<String> args, String text,
                                    int maxPerPlayer, int maxAgeDays) {
        List<Message> box = box(player);
        var queue = pending.get(player);
        long id = (box.isEmpty() ? 0 : box.getLast().id()) + (queue == null ? 1 : queue.messages().size() + 1);
        List<String> cleanArgs = new ArrayList<>();
        if (args != null) for (String a : args) { if (cleanArgs.size() >= MAX_ARGS * 2) break; cleanArgs.add(clean(a, 120)); }
        Message message = new Message(id, now, clean(source, 40), namespace, key == null ? "" : key.strip(), cleanArgs, clean(text, MAX_TEXT), false);
        List<Message> waiting = new ArrayList<>();
        if (queue != null) waiting.addAll(queue.messages());
        waiting.add(message);
        prune(waiting, now, maxPerPlayer, maxAgeDays);
        var batch = new Pending(UUID.randomUUID().toString(), waiting, maxPerPlayer, maxAgeDays);
        var delivered = deliver(player, box, batch);
        if (!delivered.isEmpty()) {
            for (int i = 0; i < delivered.size() - 1; i++) recovered.add(new Delivery(player, delivered.get(i)));
            return delivered.getLast();
        }
        pending.put(player, batch);
        // Keep a separate retry file if the mailbox itself is damaged or unavailable.
        try {
            var yaml = new YamlConfiguration();
            yaml.set("generation", batch.generation());
            yaml.set("limit", batch.limit());
            yaml.set("days", batch.days());
            for (int i = 0; i < waiting.size(); i++) encode(yaml, "messages." + (i + 1), waiting.get(i));
            AtomicFiles.write(queueFile(player), yaml);
            spooled.put(player, batch.generation());
        } catch (IOException | RuntimeException failure) {
            DebugMessages.high("[Inbox] Retry data retained in memory: " + failure);
        }
        return null;
    }

    /** Messages not older than {@code maxAgeDays}, newest first. */
    public synchronized List<Message> messages(UUID player, long now, int maxAgeDays) {
        List<Message> box = box(player), out = new ArrayList<>();
        for (int i = box.size() - 1; i >= 0; i--) if (fresh(box.get(i), now, maxAgeDays)) out.add(box.get(i));
        return out;
    }

    public synchronized int unread(UUID player, long now, int maxAgeDays) {
        int n = 0;
        for (Message m : box(player)) if (!m.read() && fresh(m, now, maxAgeDays)) n++;
        return n;
    }

    /** Marks everything as read; saves only if something changed. */
    public synchronized void markRead(UUID player) {
        markRead(player, List.copyOf(box(player)));
    }

    synchronized void markRead(UUID player, List<Message> shown) {
        Set<Message> selected = Set.copyOf(shown);
        List<Message> box = box(player);
        boolean changed = false;
        for (int i = 0; i < box.size(); i++) if (!box.get(i).read() && selected.contains(box.get(i))) { box.set(i, box.get(i).asRead()); changed = true; }
        if (changed) save(player, box);
    }

    /** Removes read messages; returns how many. */
    public synchronized int deleteRead(UUID player) {
        List<Message> box = box(player);
        return deleteRead(player, List.copyOf(box));
    }

    synchronized int deleteRead(UUID player, List<Message> confirmed) {
        List<Message> box = box(player);
        Set<Message> selected = Set.copyOf(confirmed);
        int before = box.size();
        box.removeIf(m -> m.read() && selected.contains(m));
        if (box.size() != before) save(player, box);
        return before - box.size();
    }

    /** Forgets the cached box (e.g. after the player left); the file stays. */
    public synchronized void evict(UUID player) { if (!dirty.contains(player)) { boxes.remove(player); receipts.remove(player); } }

    synchronized List<Delivery> retry() {
        for (UUID player : Set.copyOf(pending.keySet())) {
            List<Message> box = box(player);
            var batch = pending.get(player);
            if (batch == null) continue;
            for (var message : deliver(player, box, batch)) recovered.add(new Delivery(player, message));
        }
        for (UUID player : Set.copyOf(dirty)) {
            if (!pending.containsKey(player) && save(player, boxes.get(player))) evict(player);
        }
        List<Delivery> notices = List.copyOf(recovered);
        recovered.clear();
        return notices;
    }

    private Path queueFile(UUID id) { return folder.resolve("retry").resolve(id + ".yml"); }

    private void clearQueue(UUID id) {
        pending.remove(id);
        try { Files.deleteIfExists(queueFile(id)); spooled.remove(id); }
        catch (IOException failure) { DebugMessages.high("[Inbox] Cannot clear completed retry: " + failure); }
    }

    private List<Message> deliver(UUID player, List<Message> box, Pending batch) {
        String receipt = spooled.get(player);
        var next = new ArrayList<>(box);
        List<Message> delivered = new ArrayList<>();
        long id = box.isEmpty() ? 0 : box.getLast().id();
        for (var m : batch.messages()) {
            var message = new Message(++id, m.time(), m.source(), m.namespace(), m.key(), m.args(), m.text(), false);
            next.add(message);
            delivered.add(message);
        }
        prune(next, delivered.getLast().time(), batch.limit(), batch.days());
        String previous = receipts.get(player);
        if (receipt != null) receipts.put(player, receipt);
        if (!save(player, next)) {
            if (previous == null) receipts.remove(player); else receipts.put(player, previous);
            return List.of();
        }
        boxes.put(player, next);
        if (pending.containsKey(player) || receipt != null) clearQueue(player);
        return delivered;
    }

    private List<Message> box(UUID player) {
        return boxes.computeIfAbsent(player, this::load);
    }

    private Path file(UUID player) { return folder.resolve(player + ".yml"); }

    private List<Message> load(UUID player) {
        List<Message> out = new ArrayList<>();
        Path file = file(player);
        if (!Files.exists(file)) return out;
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.load(file.toFile()); }
        catch (IOException | org.bukkit.configuration.InvalidConfigurationException failure) {
            broken.add(player);
            Path aside = AtomicFiles.moveAside(file);
            java.util.logging.Logger.getLogger("Vystorm_Core").severe("[Inbox] " + file.getFileName() + " could not be read (" + failure.getMessage()
                    + "). It was kept as " + aside.getFileName() + "; this inbox is not saved until the next restart.");
            return out;
        }
        String receipt = yaml.getString("applied-queue");
        if (receipt != null) {
            receipts.put(player, receipt);
            var batch = pending.get(player);
            if (batch != null && batch.generation().equals(receipt)) clearQueue(player);
        }
        return readMessages(yaml, file);
    }

    private List<Message> readMessages(YamlConfiguration yaml, Path file) {
        List<Message> out = new ArrayList<>();
        ConfigurationSection section = yaml.getConfigurationSection("messages");
        if (section == null) return out;
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;
            try {
                out.add(new Message(Long.parseLong(id.trim()), s.getLong("time"), s.getString("source", "?"), s.getString("namespace", ""),
                        s.getString("key", ""), s.getStringList("args"), s.getString("text", ""), s.getBoolean("read")));
            } catch (NumberFormatException skipped) {
                DebugMessages.mid("[Inbox] Skipped message with invalid id " + id + " in " + file.getFileName());
            }
        }
        out.removeIf(m -> m.key().isEmpty() && m.text().isEmpty());
        out.sort(java.util.Comparator.comparingLong(Message::id));
        return out;
    }

    private boolean save(UUID player, List<Message> box) {
        dirty.add(player);
        if (broken.contains(player)) return false;
        Path file = file(player);
        try {
            if (box.isEmpty() && !spooled.containsKey(player)) { Files.deleteIfExists(file); dirty.remove(player); return true; }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.options().setHeader(List.of("Inbox of " + player + " (/vmenu inbox). Written by Vystorm Core."));
            yaml.set("applied-queue", receipts.get(player));
            for (Message message : box) encode(yaml, "messages." + message.id(), message);
            Files.createDirectories(folder);
            AtomicFiles.write(file, yaml);
            dirty.remove(player);
            return true;
        } catch (IOException | RuntimeException failure) {
            DebugMessages.high("[Inbox] " + file.getFileName() + " not saved: " + failure);
            return false;
        }
    }

    private static void encode(YamlConfiguration yaml, String k, Message m) {
        yaml.set(k + ".time", m.time());
        yaml.set(k + ".source", m.source());
        if (!m.plain()) {
            yaml.set(k + ".namespace", m.namespace());
            yaml.set(k + ".key", m.key());
            if (!m.args().isEmpty()) yaml.set(k + ".args", m.args());
        }
        if (!m.text().isEmpty()) yaml.set(k + ".text", m.text());
        if (m.read()) yaml.set(k + ".read", true);
    }

    static boolean fresh(Message m, long now, int maxAgeDays) { return maxAgeDays <= 0 || now - m.time() <= maxAgeDays * DAY; }

    static void prune(List<Message> box, long now, int maxPerPlayer, int maxAgeDays) {
        box.removeIf(m -> !fresh(m, now, maxAgeDays));
        int keep = Math.max(1, maxPerPlayer);
        while (box.size() > keep) {
            Message oldestRead = box.stream().filter(Message::read).findFirst().orElse(box.getFirst());
            box.remove(oldestRead);
        }
    }

    /** Plain single-line text without control characters or § codes, cut to {@code max}. */
    static String clean(String raw, int max) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(raw.length());
        for (char c : raw.replace('§', '&').toCharArray()) out.append(Character.isISOControl(c) ? ' ' : c);
        String s = out.toString().replaceAll("\\s{2,}", " ").strip();
        return s.length() > max ? s.substring(0, max).strip() : s;
    }
}
