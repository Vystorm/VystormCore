package Vystorm.vystorm_core.schedule.internal;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * A Folia {@code ScheduledTask} seen as a {@link BukkitTask}, so code that keeps and cancels {@code BukkitTask}s works
 * unchanged. The id is Core's own (Folia has none); {@code Bukkit.getScheduler().cancelTask(id)} does not know it.
 * A cancel before Folia handed back the task is remembered: the first run then cancels it instead of running.
 */
final class FoliaTask implements BukkitTask {
    private static final AtomicInteger IDS = new AtomicInteger(1 << 30);

    private final Plugin owner;
    private final boolean sync, repeating;
    private final FoliaDispatch dispatch;
    private final int id = IDS.incrementAndGet();
    private volatile Object handle;
    private volatile boolean cancelled, done;

    FoliaTask(Plugin owner, boolean sync, boolean repeating, FoliaDispatch dispatch) {
        this.owner = owner;this.sync = sync;this.repeating = repeating;this.dispatch = dispatch;
    }

    /** The body Folia runs; it receives the ScheduledTask itself, which may come before {@link #attach}. */
    Consumer<Object> body(Runnable action) {
        return scheduled -> {
            if (handle == null) handle = scheduled;
            if (cancelled) { dispatch.cancel(scheduled); return; }
            try { action.run(); }
            finally { if (!repeating) done = true; }
        };
    }

    /** Folia's retired callback: the entity is gone, so the task counts as cancelled. */
    Runnable retired(Runnable retired) {
        return () -> {
            cancelled = true;
            if (retired != null) retired.run();
        };
    }

    FoliaTask attach(Object scheduled) {
        if (scheduled != null && handle == null) handle = scheduled;
        if (cancelled && scheduled != null) dispatch.cancel(scheduled);
        return this;
    }

    @Override public int getTaskId() { return id; }
    @Override public Plugin getOwner() { return owner; }
    @Override public boolean isSync() { return sync; }

    @Override public boolean isCancelled() {
        if (cancelled) return true;
        Object current = handle;
        if (current == null) return false;
        String state = dispatch.state(current);
        return state.startsWith("CANCELLED");
    }

    /** True after a one-shot ran. */
    boolean done() { return done; }

    @Override public void cancel() {
        cancelled = true;
        Object current = handle;
        if (current != null) dispatch.cancel(current);
    }
}
