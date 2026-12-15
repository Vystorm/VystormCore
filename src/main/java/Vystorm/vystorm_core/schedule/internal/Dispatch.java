package Vystorm.vystorm_core.schedule.internal;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.scheduler.BukkitTask;

/**
 * One server's way of running work: the Bukkit scheduler (Paper, Purpur, Spigot) or Folia's region schedulers.
 * {@link Vystorm.vystorm_core.schedule.TaskGroup} is the only public entry; this type is Core-internal.
 * <p>Delays and periods are in ticks. A period of 0 or less means "run once"; a negative delay means "next tick"
 * ({@code runTask}), a delay of 0 or more a delayed task ({@code runTaskLater}). Every method returns a handle that
 * {@link BukkitTask#cancel()} stops, or {@code null} when nothing was scheduled (an entity that is already gone).
 */
public interface Dispatch {
    /** Work for the whole server: the main thread, on Folia the global region thread. */
    BukkitTask global(Runnable action, long delayTicks, long periodTicks);

    /** Work off every tick thread. */
    BukkitTask async(Runnable action, long delayTicks, long periodTicks);

    /** Work on the thread that owns the chunk (main thread outside Folia). */
    BukkitTask region(World world, int chunkX, int chunkZ, Runnable action, long delayTicks, long periodTicks);

    /**
     * Work on the thread that owns the entity; it follows the entity between regions. {@code retired} runs instead
     * (at most once) when the entity is removed before the work ran; a timer stops then. Outside Folia an entity counts
     * as removed when it is no longer valid (a player: no longer online).
     */
    BukkitTask entity(Entity entity, Runnable action, Runnable retired, long delayTicks, long periodTicks);

    /** True when the current thread may touch the global state (main thread, Folia: global region thread). */
    boolean ownsGlobal();

    /** True when the current thread may touch this location's chunk. */
    boolean owns(Location location);

    /** True when the current thread may touch this entity. */
    boolean owns(Entity entity);

    /** True for Folia's region threads. */
    boolean regionThreaded();

    /** Chunk coordinate of a block coordinate. */
    static int chunk(double blockCoordinate) { return ((int) Math.floor(blockCoordinate)) >> 4; }

    /** Convenience: region work at a location. */
    default BukkitTask region(Location at, Runnable action, long delayTicks, long periodTicks) {
        World world = at.getWorld();
        if (world == null) throw new IllegalArgumentException("Location without world");
        return region(world, chunk(at.getX()), chunk(at.getZ()), action, delayTicks, periodTicks);
    }
}
