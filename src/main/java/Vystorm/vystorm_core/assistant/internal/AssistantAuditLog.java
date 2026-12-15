package Vystorm.vystorm_core.assistant.internal;

import Vystorm.vystorm_core.assistant.AssistantAuditEntry;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Keeps the newest {@link #KEEP} entries in memory and appends every entry as one JSON line to
 * {@code <folder>/audit-<yyyy-MM-dd>.jsonl} on a single writer thread. Files older than {@link #KEEP_DAYS} days are
 * removed at start. A null folder keeps entries in memory only (tests).
 */
public final class AssistantAuditLog {
    static final int KEEP = 1000, KEEP_DAYS = 30, CUT = 500;
    private final Path folder;
    private final Deque<AssistantAuditEntry> entries = new ArrayDeque<>();
    private final Map<Long, Runnable> undos = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final ExecutorService writer;
    private final Logger log;

    public AssistantAuditLog(Path folder, Logger log) {
        this.folder = folder;
        this.log = log;
        this.writer = folder == null ? null : Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "Vystorm assistant audit");
            thread.setDaemon(true);
            return thread;
        });
        if (folder != null) writer.execute(this::prune);
    }

    /** Adds an entry; {@code undo} may be null. Returns it. */
    public AssistantAuditEntry add(String asker, UUID askerId, String tool, String params, String status, String result, Runnable undo) {
        long id = ids.incrementAndGet();
        AssistantAuditEntry entry = new AssistantAuditEntry(id, System.currentTimeMillis(), asker, askerId, tool, cut(params), status,
                cut(result), undo != null);
        if (undo != null) undos.put(id, undo);
        synchronized (entries) {
            entries.addFirst(entry);
            while (entries.size() > KEEP) undos.remove(entries.removeLast().id());
        }
        if (writer != null) writer.execute(() -> write(entry));
        return entry;
    }

    public List<AssistantAuditEntry> recent(int limit) {
        synchronized (entries) {
            List<AssistantAuditEntry> out = new ArrayList<>(Math.min(Math.max(limit, 0), entries.size()));
            for (AssistantAuditEntry entry : entries) {
                if (out.size() >= limit) break;
                out.add(entry.undoable() && !undos.containsKey(entry.id()) ? copy(entry, false) : entry);
            }
            return out;
        }
    }

    /** Takes the undo of entry {@code id} out (it runs once at most), or null. */
    Runnable takeUndo(long id) { return undos.remove(id); }

    /** Puts an undo back when running it failed. */
    void restoreUndo(long id, Runnable undo) { undos.put(id, undo); }

    public void close() {
        if (writer == null) return;
        writer.shutdown();
        try { writer.awaitTermination(3, TimeUnit.SECONDS); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
    }

    private static AssistantAuditEntry copy(AssistantAuditEntry e, boolean undoable) {
        return new AssistantAuditEntry(e.id(), e.time(), e.asker(), e.askerId(), e.tool(), e.params(), e.status(), e.result(), undoable);
    }

    static String cut(String text) {
        if (text == null) return "";
        String flat = text.replace('\n', ' ').replace('\r', ' ');
        return flat.length() > CUT ? flat.substring(0, CUT) + "…" : flat;
    }

    private void write(AssistantAuditEntry entry) {
        JsonObject line = new JsonObject();
        line.addProperty("id", entry.id());
        line.addProperty("time", Instant.ofEpochMilli(entry.time()).toString());
        line.addProperty("asker", entry.asker());
        if (entry.askerId() != null) line.addProperty("askerId", entry.askerId().toString());
        line.addProperty("tool", entry.tool());
        line.addProperty("params", entry.params());
        line.addProperty("status", entry.status());
        line.addProperty("result", entry.result());
        line.addProperty("undo", entry.undoable());
        try {
            Files.createDirectories(folder);
            Path file = folder.resolve("audit-" + LocalDate.now(ZoneId.systemDefault()) + ".jsonl");
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException failure) {
            if (log != null) log.warning("Assistant audit line not written: " + failure.getMessage());
        }
    }

    private void prune() {
        if (!Files.isDirectory(folder)) return;
        LocalDate oldest = LocalDate.now(ZoneId.systemDefault()).minusDays(KEEP_DAYS);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "audit-*.jsonl")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                try {
                    if (LocalDate.parse(name.substring(6, name.length() - 6)).isBefore(oldest)) Files.deleteIfExists(file);
                } catch (RuntimeException | IOException skip) { /* not one of ours, or locked */ }
            }
        } catch (IOException failure) {
            if (log != null) log.fine("Assistant audit folder not pruned: " + failure.getMessage());
        }
    }
}
