package Vystorm.vystorm_core.schedule.internal;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Folia's schedulers (global region, region, entity, async), reached by reflection only: Core is built and link-checked
 * against servers without them (Spigot), so no class of Core names a Folia type directly. The methods are looked up
 * once on the Paper interfaces; any server that implements them works (also test doubles).
 * <p>Folia's rules: region, global and entity delays are at least 1 tick; async delays are wall time (1 tick = 50 ms).
 */
public final class FoliaDispatch implements Dispatch {
    private static final String PKG = "io.papermc.paper.threadedregions.scheduler.";

    /** The looked-up methods; one instance per class loader is enough. */
    static final class Api {
        final Method globalScheduler, regionScheduler, asyncScheduler, entityScheduler;
        final Method globalRun, globalDelayed, globalRate;
        final Method regionRun, regionDelayed, regionRate;
        final Method asyncNow, asyncDelayed, asyncRate;
        final Method entityRun, entityDelayed, entityRate;
        final Method taskCancel, taskState;
        final Method ownsLocation, ownsEntity, globalThread;

        Api() throws ReflectiveOperationException {
            Class<?> global = Class.forName(PKG + "GlobalRegionScheduler");
            Class<?> region = Class.forName(PKG + "RegionScheduler");
            Class<?> async = Class.forName(PKG + "AsyncScheduler");
            Class<?> entity = Class.forName(PKG + "EntityScheduler");
            Class<?> task = Class.forName(PKG + "ScheduledTask");
            globalScheduler = Server.class.getMethod("getGlobalRegionScheduler");
            regionScheduler = Server.class.getMethod("getRegionScheduler");
            asyncScheduler = Server.class.getMethod("getAsyncScheduler");
            entityScheduler = Entity.class.getMethod("getScheduler");
            globalRun = global.getMethod("run", Plugin.class, Consumer.class);
            globalDelayed = global.getMethod("runDelayed", Plugin.class, Consumer.class, long.class);
            globalRate = global.getMethod("runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);
            regionRun = region.getMethod("run", Plugin.class, World.class, int.class, int.class, Consumer.class);
            regionDelayed = region.getMethod("runDelayed", Plugin.class, World.class, int.class, int.class, Consumer.class, long.class);
            regionRate = region.getMethod("runAtFixedRate", Plugin.class, World.class, int.class, int.class, Consumer.class, long.class, long.class);
            asyncNow = async.getMethod("runNow", Plugin.class, Consumer.class);
            asyncDelayed = async.getMethod("runDelayed", Plugin.class, Consumer.class, long.class, TimeUnit.class);
            asyncRate = async.getMethod("runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class, TimeUnit.class);
            entityRun = entity.getMethod("run", Plugin.class, Consumer.class, Runnable.class);
            entityDelayed = entity.getMethod("runDelayed", Plugin.class, Consumer.class, Runnable.class, long.class);
            entityRate = entity.getMethod("runAtFixedRate", Plugin.class, Consumer.class, Runnable.class, long.class, long.class);
            taskCancel = task.getMethod("cancel");
            taskState = task.getMethod("getExecutionState");
            ownsLocation = Server.class.getMethod("isOwnedByCurrentRegion", Location.class);
            ownsEntity = Server.class.getMethod("isOwnedByCurrentRegion", Entity.class);
            globalThread = Server.class.getMethod("isGlobalTickThread");
        }
    }

    private static volatile Api api;

    static Api api() {
        Api found = api;
        if (found != null) return found;
        try { return api = new Api(); }
        catch (ReflectiveOperationException missing) { throw new IllegalStateException("Folia scheduler API not found", missing); }
    }

    private final Plugin plugin;
    private final Server server;

    public FoliaDispatch(Plugin plugin, Server server) { this.plugin = plugin;this.server = server; }

    @Override public BukkitTask global(Runnable action, long delayTicks, long periodTicks) {
        Api a = api();
        FoliaTask task = new FoliaTask(plugin, true, periodTicks > 0, this);
        Object scheduler = call(a.globalScheduler, server);
        Object handle;
        if (periodTicks > 0) handle = call(a.globalRate, scheduler, plugin, task.body(action), Math.max(1, delayTicks), periodTicks);
        else if (delayTicks >= 1) handle = call(a.globalDelayed, scheduler, plugin, task.body(action), delayTicks);
        else handle = call(a.globalRun, scheduler, plugin, task.body(action));
        return task.attach(handle);
    }

    @Override public BukkitTask async(Runnable action, long delayTicks, long periodTicks) {
        Api a = api();
        FoliaTask task = new FoliaTask(plugin, false, periodTicks > 0, this);
        Object scheduler = call(a.asyncScheduler, server);
        Object handle;
        if (periodTicks > 0) handle = call(a.asyncRate, scheduler, plugin, task.body(action), Math.max(0, delayTicks) * 50L, periodTicks * 50L, TimeUnit.MILLISECONDS);
        else if (delayTicks >= 1) handle = call(a.asyncDelayed, scheduler, plugin, task.body(action), delayTicks * 50L, TimeUnit.MILLISECONDS);
        else handle = call(a.asyncNow, scheduler, plugin, task.body(action));
        return task.attach(handle);
    }

    @Override public BukkitTask region(World world, int chunkX, int chunkZ, Runnable action, long delayTicks, long periodTicks) {
        Api a = api();
        FoliaTask task = new FoliaTask(plugin, true, periodTicks > 0, this);
        Object scheduler = call(a.regionScheduler, server);
        Object handle;
        if (periodTicks > 0) handle = call(a.regionRate, scheduler, plugin, world, chunkX, chunkZ, task.body(action), Math.max(1, delayTicks), periodTicks);
        else if (delayTicks >= 1) handle = call(a.regionDelayed, scheduler, plugin, world, chunkX, chunkZ, task.body(action), delayTicks);
        else handle = call(a.regionRun, scheduler, plugin, world, chunkX, chunkZ, task.body(action));
        return task.attach(handle);
    }

    @Override public BukkitTask entity(Entity entity, Runnable action, Runnable retired, long delayTicks, long periodTicks) {
        Api a = api();
        FoliaTask task = new FoliaTask(plugin, true, periodTicks > 0, this);
        Runnable onRetired = task.retired(retired);
        Object scheduler = call(a.entityScheduler, entity);
        Object handle;
        if (periodTicks > 0) handle = call(a.entityRate, scheduler, plugin, task.body(action), onRetired, Math.max(1, delayTicks), periodTicks);
        else if (delayTicks >= 1) handle = call(a.entityDelayed, scheduler, plugin, task.body(action), onRetired, delayTicks);
        else handle = call(a.entityRun, scheduler, plugin, task.body(action), onRetired);
        // null: the entity was already removed; Folia scheduled nothing.
        return handle == null ? null : task.attach(handle);
    }

    @Override public boolean ownsGlobal() { return (Boolean) call(api().globalThread, server); }
    @Override public boolean owns(Location location) { return (Boolean) call(api().ownsLocation, server, location); }
    @Override public boolean owns(Entity entity) { return (Boolean) call(api().ownsEntity, server, entity); }
    @Override public boolean regionThreaded() { return true; }

    void cancel(Object handle) { call(api().taskCancel, handle); }

    /** "CANCELLED", "CANCELLED_RUNNING", "FINISHED", "RUNNING", "IDLE"; never null. */
    String state(Object handle) {
        Object state = call(api().taskState, handle);
        return state == null ? "IDLE" : state.toString();
    }

    static Object call(Method method, Object target, Object... args) {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException(cause);
        } catch (IllegalAccessException denied) { throw new IllegalStateException(denied); }
    }
}
