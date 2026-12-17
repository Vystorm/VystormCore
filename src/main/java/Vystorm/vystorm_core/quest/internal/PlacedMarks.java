package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * Remembers in the chunk which blocks players placed, so placing and breaking the same ore again does not fill a
 * {@code mine} objective. Only blocks some quest asks for are recorded (see {@link QuestService#mines}). A chunk's
 * marks are only read and written on the thread that owns the chunk (Folia: its region thread), so the maps are concurrent.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
final class PlacedMarks implements Listener {
    private record ChunkId(UUID world, int x, int z) {}

    /** Marks of loaded chunks that have or had some. */
    private final Map<ChunkId, Set<Integer>> loaded = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<ChunkId> dirty = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private NamespacedKey key;

    PlacedMarks() {}

    /** Tests: without Core's plugin instance. */
    PlacedMarks(NamespacedKey key) { this.key = key; }

    private NamespacedKey key() {
        if (key == null) key = new NamespacedKey(main.getPlugin(), "quest_placed");
        return key;
    }

    private static int pack(int x, int y, int z) { return ((y + 4096) << 8) | ((x & 15) << 4) | (z & 15); }

    private static ChunkId id(World world, int x, int z) { return new ChunkId(world.getUID(), x >> 4, z >> 4); }

    private Set<Integer> marks(ChunkId id, World world) {
        Set<Integer> known = loaded.get(id);
        if (known != null) return known;
        Set<Integer> marks = java.util.concurrent.ConcurrentHashMap.newKeySet();
        if (world.isChunkLoaded(id.x(), id.z())) {
            int[] raw = world.getChunkAt(id.x(), id.z()).getPersistentDataContainer().get(key(), PersistentDataType.INTEGER_ARRAY);
            if (raw != null) for (int value : raw) marks.add(value);
            loaded.put(id, marks);
        }
        return marks;
    }

    void mark(Block block) {
        ChunkId id = id(block.getWorld(), block.getX(), block.getZ());
        if (marks(id, block.getWorld()).add(pack(block.getX(), block.getY(), block.getZ()))) dirty.add(id);
    }

    /** Whether a player placed the block here; the mark is gone afterwards. */
    boolean take(World world, int x, int y, int z) {
        if (world == null) return false;
        ChunkId id = id(world, x, z);
        boolean was = marks(id, world).remove(pack(x, y, z));
        if (was) dirty.add(id);
        return was;
    }

    boolean take(Block block) { return take(block.getWorld(), block.getX(), block.getY(), block.getZ()); }

    boolean take(Location at) { return take(at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ()); }

    private void flush(ChunkId id, Chunk chunk) {
        if (!dirty.remove(id)) return;
        Set<Integer> marks = loaded.getOrDefault(id, Set.of());
        if (marks.isEmpty()) chunk.getPersistentDataContainer().remove(key());
        else chunk.getPersistentDataContainer().set(key(), PersistentDataType.INTEGER_ARRAY, marks.stream().mapToInt(Integer::intValue).toArray());
    }

    /** Writes every changed chunk now; on Folia only the chunks this thread owns (Core stopping: the rest is lost). */
    void flushAll() {
        for (ChunkId id : Set.copyOf(dirty)) flushHere(id);
    }

    /** Writes every changed chunk, each on the thread that owns it (at once on Paper, Purpur and Spigot). */
    void flushAll(TaskGroup group) {
        if (!TaskGroup.regionThreaded()) { flushAll(); return; }
        for (ChunkId id : Set.copyOf(dirty)) {
            World world = Bukkit.getWorld(id.world());
            if (world == null) { dirty.remove(id); continue; }
            group.region(world, id.x(), id.z(), () -> flushHere(id));
        }
    }

    private void flushHere(ChunkId id) {
        World world = Bukkit.getWorld(id.world());
        if (world == null) { dirty.remove(id); return; }
        if (TaskGroup.regionThreaded() && !TaskGroup.owns(new Location(world, id.x() << 4, 0, id.z() << 4))) return;
        if (world.isChunkLoaded(id.x(), id.z())) flush(id, world.getChunkAt(id.x(), id.z()));
        else dirty.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void unload(ChunkUnloadEvent event) {
        ChunkId id = new ChunkId(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
        if (!loaded.containsKey(id)) return;
        flush(id, event.getChunk());
        loaded.remove(id);
    }

    /** A planted sapling grew: the tree is natural. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void grow(StructureGrowEvent event) {
        for (BlockState state : event.getBlocks()) take(state.getWorld(), state.getX(), state.getY(), state.getZ());
    }
}
