package Vystorm.vystorm_core.schedule;

import Vystorm.vystorm_core.schedule.internal.Dispatch;
import Vystorm.vystorm_core.schedule.internal.Dispatchers;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Gruppe von Scheduler-Tasks eines Plugin-Teils. {@link #cancel()} beendet nur die eigenen Tasks (nie alle Tasks des
 * Plugins). Fehler in einem Task werden abgefangen und höchstens alle 30 Sekunden geloggt; der Task läuft weiter.
 * <p>Preferred access: {@code api.tasks()}.
 * <h2>Threads (Folia, since 0.88.0)</h2>
 * On Paper, Purpur and Spigot there is one main thread: {@link #now}, {@link #later}, {@link #timer}, the
 * {@code region*} and the {@code entity*} methods all run there. On Folia every region of the world has its own
 * thread and the Bukkit scheduler does not exist; Core then uses Folia's schedulers:
 * <ul>
 * <li>{@link #now}, {@link #later}, {@link #timer}: the global region thread (world time, weather, console commands,
 * plugin-wide bookkeeping). Never touch a player, an entity or a block there.</li>
 * <li>{@link #region(Location, Runnable)} and its variants: the thread that owns that chunk (blocks, block entities,
 * entities near it).</li>
 * <li>{@link #entity(Entity, Runnable)} and its variants: the thread that owns the entity; the work follows it
 * between regions and stops when it is removed (a player: when he leaves). Opening inventories, messages that read
 * player state, teleports start here.</li>
 * <li>{@link #async} and its variants: no tick thread (files, network).</li>
 * </ul>
 * Every kind is tracked: {@link #cancel()} and {@link #close()} stop all of them. The returned {@link BukkitTask} can
 * be kept and cancelled as before; on Folia its id is Core's own and unknown to {@code Bukkit.getScheduler()}.
 */
public final class TaskGroup implements AutoCloseable {
    /**
     * Server features a plugin may check with {@link #supports(String)} before it relies on them. All are present
     * on Paper, Purpur and Spigot; Folia lacks them.
     * @since 0.88.0
     */
    public static final class ServerFeature {
        private ServerFeature() {}
        /** Creating, loading or unloading worlds while the server runs ({@code WorldCreator}, {@code unloadWorld}). */
        public static final String RUNTIME_WORLDS = "runtime-worlds";
        /** {@code Bukkit.getScheduler()} and {@code BukkitRunnable}. */
        public static final String BUKKIT_SCHEDULER = "bukkit-scheduler";
        /** One main thread that may touch every world, entity and player. */
        public static final String MAIN_THREAD = "main-thread";
        /** {@code Entity.teleport(..)} that returns at once (Folia only has {@code teleportAsync}). */
        public static final String SYNC_TELEPORT = "sync-teleport";
        /** The server's main scoreboard and new scoreboards. */
        public static final String SCOREBOARDS = "scoreboards";
    }

    private static final Set<String> TOLD = ConcurrentHashMap.newKeySet();

    private final Plugin plugin;private final String name;
    private final Set<BukkitTask> tasks = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile long warnAfter;private volatile boolean closed;
    private final java.util.concurrent.atomic.AtomicInteger tracked = new java.util.concurrent.atomic.AtomicInteger();

    private TaskGroup(Plugin plugin, String name) { this.plugin = plugin;this.name = name; }

    public static TaskGroup of(Plugin plugin, String name) { return new TaskGroup(plugin, name); }

    /** Repeating work on the main thread (Folia: global region thread). */
    public BukkitTask timer(long delayTicks, long periodTicks, Runnable action) { return track(dispatch().global(guard(action), delayTicks, periodTicks), null); }
    /** Work after a delay on the main thread (Folia: global region thread). */
    public BukkitTask later(long delayTicks, Runnable action) { OneShot shot = new OneShot();return track(dispatch().global(shot.wrap(guard(action)), Math.max(0, delayTicks), 0), shot); }
    /** Work on the next tick of the main thread (Folia: global region thread). */
    public BukkitTask now(Runnable action) { OneShot shot = new OneShot();return track(dispatch().global(shot.wrap(guard(action)), -1, 0), shot); }
    public BukkitTask async(Runnable action) { OneShot shot = new OneShot();return track(dispatch().async(shot.wrap(guard(action)), -1, 0), shot); }
    public BukkitTask asyncTimer(long delayTicks, long periodTicks, Runnable action) { return track(dispatch().async(guard(action), delayTicks, periodTicks), null); }

    /** Work off the tick threads after a delay. @since 0.88.0 */
    public BukkitTask asyncLater(long delayTicks, Runnable action) {
        OneShot shot = new OneShot();
        return track(dispatch().async(shot.wrap(guard(action)), Math.max(0, delayTicks), 0), shot);
    }

    /** Work on the next tick of the thread that owns this location's chunk. @since 0.88.0 */
    public BukkitTask region(Location at, Runnable action) { return regionLater(at, -1, action); }

    /** Work on the thread that owns this location's chunk, after a delay. @since 0.88.0 */
    public BukkitTask regionLater(Location at, long delayTicks, Runnable action) {
        Objects.requireNonNull(at, "at");
        OneShot shot = new OneShot();
        return track(dispatch().region(at, shot.wrap(guard(action)), delayTicks, 0), shot);
    }

    /** Repeating work on the thread that owns this location's chunk. @since 0.88.0 */
    public BukkitTask regionTimer(Location at, long delayTicks, long periodTicks, Runnable action) {
        Objects.requireNonNull(at, "at");
        return track(dispatch().region(at, guard(action), delayTicks, Math.max(1, periodTicks)), null);
    }

    /** Work on the next tick of the thread that owns chunk {@code chunkX}/{@code chunkZ} of the world. @since 0.88.0 */
    public BukkitTask region(World world, int chunkX, int chunkZ, Runnable action) {
        Objects.requireNonNull(world, "world");
        OneShot shot = new OneShot();
        return track(dispatch().region(world, chunkX, chunkZ, shot.wrap(guard(action)), -1, 0), shot);
    }

    /**
     * Work on the next tick of the thread that owns the entity. Does not run when the entity is gone by then (a player
     * who left). Returns {@code null} when Folia already knows the entity is gone. @since 0.88.0
     */
    public BukkitTask entity(Entity entity, Runnable action) { return entityLater(entity, -1, action, null); }

    /** Like {@link #entity(Entity, Runnable)}, after a delay. @since 0.88.0 */
    public BukkitTask entityLater(Entity entity, long delayTicks, Runnable action) { return entityLater(entity, delayTicks, action, null); }

    /** Like {@link #entityLater(Entity, long, Runnable)}; {@code retired} runs instead when the entity is gone first. @since 0.88.0 */
    public BukkitTask entityLater(Entity entity, long delayTicks, Runnable action, Runnable retired) {
        Objects.requireNonNull(entity, "entity");
        OneShot shot = new OneShot();
        Runnable onRetired = shot.wrap(retired == null ? () -> {} : guard(retired));
        return track(dispatch().entity(entity, shot.wrap(guard(action)), onRetired, delayTicks, 0), shot);
    }

    /** Repeating work on the thread that owns the entity; it stops when the entity is gone. @since 0.88.0 */
    public BukkitTask entityTimer(Entity entity, long delayTicks, long periodTicks, Runnable action) {
        Objects.requireNonNull(entity, "entity");
        return track(dispatch().entity(entity, guard(action), null, delayTicks, Math.max(1, periodTicks)), null);
    }

    /**
     * Runs {@code action} for every online player on the thread that owns that player: at once for each player the
     * current thread owns (always on the main thread of Paper, Purpur and Spigot), otherwise on the player's next tick.
     * The usual replacement for a global timer that loops over {@code Bukkit.getOnlinePlayers()}. @since 0.88.0
     */
    public void eachPlayer(Consumer<? super Player> action) {
        Objects.requireNonNull(action, "action");
        Dispatch dispatch = dispatch();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (dispatch.owns(player)) guard(() -> action.accept(player)).run();
            else entity(player, () -> action.accept(player));
        }
    }

    /**
     * Runs {@code action} for this entity at once when the current thread owns it, otherwise on its next tick.
     * Returns true when it ran at once. @since 0.88.0
     */
    public boolean runFor(Entity entity, Runnable action) {
        Objects.requireNonNull(entity, "entity");
        if (dispatch().owns(entity)) { action.run(); return true; }
        entity(entity, action);
        return false;
    }

    /**
     * Runs {@code action} at once when the current thread may touch the global state, otherwise on the next tick of
     * the main thread (Folia: global region thread). Returns true when it ran at once. @since 0.88.0
     */
    public boolean runGlobal(Runnable action) {
        if (dispatch().ownsGlobal()) { action.run(); return true; }
        now(action);
        return false;
    }

    /**
     * The value of {@code work} computed on the main thread (Folia: global region thread); at once when already
     * there. Replaces {@code Bukkit.getScheduler().callSyncMethod}. @since 0.88.0
     */
    public <T> CompletableFuture<T> call(Supplier<T> work) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Runnable compute = () -> complete(result, work);
        if (dispatch().ownsGlobal()) compute.run();
        else now(compute);
        return result;
    }

    /**
     * The value of {@code work} computed on the thread that owns the entity; at once when already there. Completes
     * exceptionally when the entity is gone first. @since 0.88.0
     */
    public <T> CompletableFuture<T> call(Entity entity, Supplier<T> work) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Runnable compute = () -> complete(result, work);
        if (dispatch().owns(entity)) compute.run();
        else {
            BukkitTask task = entityLater(entity, -1, compute,
                    () -> result.completeExceptionally(new IllegalStateException("Entity removed before the task ran")));
            if (task == null) result.completeExceptionally(new IllegalStateException("Entity removed"));
        }
        return result;
    }

    /**
     * Runs {@code commandLine} as the console on the thread that may run console commands (main thread; Folia: global
     * region thread), at once when already there. The future completes with {@code Bukkit.dispatchCommand}'s answer, or
     * exceptionally when the command threw. Folia refuses console commands from region and entity threads. @since 0.88.0
     */
    public CompletableFuture<Boolean> console(String commandLine) {
        Objects.requireNonNull(commandLine, "commandLine");
        return call(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), commandLine));
    }

    /**
     * Runs {@code commandLine} as the player on the thread that owns him, at once when already there. Completes
     * exceptionally when he left first or the command threw. @since 0.88.0
     */
    public CompletableFuture<Boolean> command(Player player, String commandLine) {
        Objects.requireNonNull(player, "player");Objects.requireNonNull(commandLine, "commandLine");
        return call(player, () -> player.performCommand(commandLine));
    }

    private static <T> void complete(CompletableFuture<T> result, Supplier<T> work) {
        try { result.complete(work.get()); }
        catch (Throwable failure) { result.completeExceptionally(failure); }
    }

    /**
     * Beendet alle Tasks dieser Gruppe. Die Gruppe bleibt danach nutzbar. Jeder Task wird genau einmal abgebrochen – von
     * dem Aufruf, der ihn aus der Gruppe nimmt –, auch wenn {@code cancel}/{@code close} gleichzeitig aus mehreren
     * Threads kommen; ein währenddessen eingetragener Task geht nicht verloren. Covers every kind (global, region,
     * entity, async).
     */
    public void cancel() { for (BukkitTask task : Set.copyOf(tasks)) if (tasks.remove(task)) task.cancel(); }

    public int size() { tasks.removeIf(BukkitTask::isCancelled); return tasks.size(); }

    @Override public void close() { closed = true; cancel(); }

    // ---- server facts (static, mirrored on TaskGroupInterface) ----

    /** True on Folia: every region has its own thread, see the class comment. @since 0.88.0 */
    public static boolean regionThreaded() { return Dispatchers.folia(); }

    /** True when the current thread may touch the global state (main thread; Folia: global region thread). @since 0.88.0 */
    public static boolean ownsGlobal() { return Dispatchers.of(null).ownsGlobal(); }

    /** True when the current thread may touch this location's chunk (always the main thread outside Folia). @since 0.88.0 */
    public static boolean owns(Location location) { return Dispatchers.of(null).owns(location); }

    /** True when the current thread may touch this entity (always the main thread outside Folia). @since 0.88.0 */
    public static boolean owns(Entity entity) { return Dispatchers.of(null).owns(entity); }

    /** True when the server has this {@link ServerFeature}; unknown names are false. @since 0.88.0 */
    public static boolean supports(String feature) {
        if (feature == null) return false;
        return switch (feature) {
            case ServerFeature.RUNTIME_WORLDS, ServerFeature.BUKKIT_SCHEDULER, ServerFeature.MAIN_THREAD,
                 ServerFeature.SYNC_TELEPORT, ServerFeature.SCOREBOARDS -> !regionThreaded();
            default -> false;
        };
    }

    /**
     * Writes one console line (once per plugin, feature and {@code what}) that {@code what} is skipped because the
     * server lacks {@code feature}. Returns false so callers can write {@code return TaskGroup.unsupported(..)}.
     * @since 0.88.0
     */
    public static boolean unsupported(Plugin plugin, String feature, String what) {
        String key = (plugin == null ? "?" : plugin.getName()) + '|' + feature + '|' + what;
        if (TOLD.add(key)) {
            String line = what + " is not available on this server (missing: " + feature + (regionThreaded() ? ", Folia" : "") + "); skipped.";
            if (plugin != null) plugin.getLogger().warning(line);
            else Bukkit.getLogger().warning(line);
        }
        return false;
    }

    private Dispatch dispatch() { return Dispatchers.of(plugin); }

    private BukkitTask track(BukkitTask task, OneShot shot) {
        if (task == null) return null;
        if (closed) { task.cancel(); throw new IllegalStateException("Task group " + name + " is closed"); }
        // Abgebrochene Tasks nur gelegentlich aussortieren, damit viele kurze Tasks nicht jedes Mal die ganze Menge prüfen.
        if ((tracked.incrementAndGet() & 63) == 0) tasks.removeIf(BukkitTask::isCancelled);
        // Einmal-Tasks gelten nach dem Lauf nicht als abgebrochen; sie tragen sich deshalb selbst aus.
        if (shot == null || shot.attach(task)) {
            tasks.add(task);
            // close() kann zwischen der Prüfung oben und dem Eintragen gelaufen sein: dann hier abbrechen (genau einmal).
            if (closed) {
                if (tasks.remove(task)) task.cancel();
                throw new IllegalStateException("Task group " + name + " is closed");
            }
        }
        return task;
    }

    /** Entfernt einen Einmal-Task nach seinem Lauf aus der Gruppe, auch wenn er vor dem Eintragen schon lief. */
    private final class OneShot {
        private BukkitTask task;private boolean done;

        Runnable wrap(Runnable action) {
            return () -> {
                try { action.run(); }
                finally { finish(); }
            };
        }

        synchronized boolean attach(BukkitTask scheduled) { task = scheduled;return !done; }

        private void finish() {
            BukkitTask ran;
            synchronized (this) { done = true;ran = task; }
            if (ran != null) tasks.remove(ran);
        }
    }

    private Runnable guard(Runnable action) {
        return () -> {
            try { action.run(); }
            catch (RuntimeException | LinkageError failure) {
                long now = System.currentTimeMillis();
                if (now < warnAfter) return;
                warnAfter = now + 30_000L;
                plugin.getLogger().log(Level.WARNING, "Task in " + name + " failed", failure);
            }
        };
    }
}
