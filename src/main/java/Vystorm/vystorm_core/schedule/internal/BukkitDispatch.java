package Vystorm.vystorm_core.schedule.internal;

import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

/** The Bukkit scheduler: every kind except async runs on the one main thread (Paper, Purpur, Spigot). */
public final class BukkitDispatch implements Dispatch {
    private final Plugin plugin;
    private final BukkitScheduler scheduler;

    public BukkitDispatch(Plugin plugin, BukkitScheduler scheduler) { this.plugin = plugin;this.scheduler = scheduler; }

    @Override public BukkitTask global(Runnable action, long delayTicks, long periodTicks) {
        if (periodTicks > 0) return scheduler.runTaskTimer(plugin, action, delayTicks, periodTicks);
        if (delayTicks >= 0) return scheduler.runTaskLater(plugin, action, delayTicks);
        return scheduler.runTask(plugin, action);
    }

    @Override public BukkitTask async(Runnable action, long delayTicks, long periodTicks) {
        if (periodTicks > 0) return scheduler.runTaskTimerAsynchronously(plugin, action, delayTicks, periodTicks);
        if (delayTicks >= 0) return scheduler.runTaskLaterAsynchronously(plugin, action, delayTicks);
        return scheduler.runTaskAsynchronously(plugin, action);
    }

    @Override public BukkitTask region(World world, int chunkX, int chunkZ, Runnable action, long delayTicks, long periodTicks) {
        return global(action, delayTicks, periodTicks);
    }

    @Override public BukkitTask entity(Entity entity, Runnable action, Runnable retired, long delayTicks, long periodTicks) {
        AtomicBoolean gone = new AtomicBoolean();
        BukkitTask[] self = new BukkitTask[1];
        Runnable guarded = () -> {
            if (gone.get()) return;
            if (!alive(entity)) {
                gone.set(true);
                if (self[0] != null) self[0].cancel();
                if (retired != null) retired.run();
                return;
            }
            action.run();
        };
        BukkitTask task = global(guarded, delayTicks, periodTicks);
        self[0] = task;
        return task;
    }

    /** Folia retires an entity's tasks when it leaves the world; a player stays while he is online (also dead). */
    static boolean alive(Entity entity) {
        return entity instanceof Player player ? player.isOnline() : entity.isValid();
    }

    /** Without a server (plain unit tests) the caller counts as the main thread. */
    private static boolean primary() { return Bukkit.getServer() == null || Bukkit.isPrimaryThread(); }

    @Override public boolean ownsGlobal() { return primary(); }
    @Override public boolean owns(Location location) { return primary(); }
    @Override public boolean owns(Entity entity) { return primary(); }
    @Override public boolean regionThreaded() { return false; }
}
