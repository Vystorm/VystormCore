package Vystorm.vystorm_core.panel.internal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Terrain cache of situation maps (0.76.0, capability {@code panel-map}): per chunk column the top block's height
 * and base map colour. Maps only ask ({@link #wantAround}, nearest chunks first); the sampler runs in {@link #tick}
 * with a budget of chunks per call, so drawing never samples on the spot. The sampler never loads a chunk: an
 * unloaded chunk is remembered as such and asked again after {@link #UNLOADED_RETRY_MS}; a sampled column is asked
 * again after {@link #FRESH_MS} and keeps its old pixels meanwhile. At most {@code maxColumns} entries, oldest first
 * out. Server thread only. Core-internal.
 */
final class PanelMapTerrain {
    /** Nothing known: drawn dark. */
    static final int UNKNOWN = Integer.MIN_VALUE;
    static final long FRESH_MS = 30_000, UNLOADED_RETRY_MS = 5_000;
    /** Queue cap: a map never asks for more than this many chunks at once. */
    static final int MAX_QUEUE = 8192;

    /** One chunk's top blocks, index {@code (z & 15) * 16 + (x & 15)}; {@code bases} are map base colours 0..63 (0 = none). */
    record Column(short[] heights, byte[] bases) {
        Column {
            if (heights.length != 256 || bases.length != 256) throw new IllegalArgumentException("a chunk column has 256 entries");
        }
    }

    /** Reads one loaded chunk; null when it is not loaded (or the world is gone). Must never load a chunk. */
    interface Sampler { Column sample(String world, int cx, int cz); }

    private record Key(String world, int cx, int cz) {}

    private record Entry(Column column, long at) {}

    private final Sampler sampler;
    private final LongSupplier millis;
    private final int maxColumns;
    private final LinkedHashMap<Key, Entry> cache = new LinkedHashMap<>();
    private final LinkedHashSet<Key> queue = new LinkedHashSet<>();
    private long generation;
    private Key lastKey;
    private Entry lastEntry;

    PanelMapTerrain(Sampler sampler, LongSupplier millis, int maxColumns) {
        this.sampler = Objects.requireNonNull(sampler);
        this.millis = Objects.requireNonNull(millis);
        this.maxColumns = Math.max(1, maxColumns);
    }

    static int pack(int height, int base) { return height * 256 + (base & 0xFF); }
    static int height(int packed) { return packed >> 8; }
    static int base(int packed) { return packed & 0xFF; }

    /** Grows by one whenever a tick sampled anything; maps redraw when it moved. */
    long generation() { return generation; }

    int queued() { return queue.size(); }

    /** Packed height and base colour of block {@code (x, z)}, or {@link #UNKNOWN}. Never samples. */
    int at(String world, int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        Entry e;
        if (lastKey != null && lastKey.cx == cx && lastKey.cz == cz && lastKey.world.equals(world)) {
            e = lastEntry;
        } else {
            Key k = new Key(world, cx, cz);
            e = cache.get(k);
            lastKey = k;
            lastEntry = e;
        }
        if (e == null || e.column == null) return UNKNOWN;
        int i = (z & 15) * 16 + (x & 15);
        return pack(e.column.heights()[i], e.column.bases()[i]);
    }

    /** Queues chunk {@code (cx, cz)} unless it is known and fresh. */
    void want(String world, int cx, int cz) {
        Key k = new Key(world, cx, cz);
        Entry e = cache.get(k);
        long now = millis.getAsLong();
        if (e != null && now - e.at < (e.column == null ? UNLOADED_RETRY_MS : FRESH_MS)) return;
        if (queue.size() < MAX_QUEUE) queue.add(k);
    }

    /** Queues every chunk a {@code w x h} pixel canvas of {@code spec} shows, in rings from the centre chunk outwards. */
    void wantAround(PanelMapSpec spec, int w, int h) {
        int[] a = PanelMapRaster.world(spec, w, h, 0, 0), b = PanelMapRaster.world(spec, w, h, w - 1, h - 1);
        int x0 = a[0] >> 4, z0 = a[1] >> 4, x1 = b[0] >> 4, z1 = b[1] >> 4;
        int cx = ((int) Math.floor(spec.x())) >> 4, cz = ((int) Math.floor(spec.z())) >> 4;
        int rings = Math.max(Math.max(cx - x0, x1 - cx), Math.max(cz - z0, z1 - cz));
        for (int r = 0; r <= rings; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;   // only the ring itself
                    int x = cx + dx, z = cz + dz;
                    if (x >= x0 && x <= x1 && z >= z0 && z <= z1) want(spec.world(), x, z);
                }
            }
        }
    }

    /** Samples at most {@code budget} queued chunks; returns how many. */
    int tick(int budget) {
        int done = 0;
        Iterator<Key> it = queue.iterator();
        while (done < budget && it.hasNext()) {
            Key k = it.next();
            it.remove();
            Column c;
            try { c = sampler.sample(k.world, k.cx, k.cz); }
            catch (RuntimeException | LinkageError failed) { c = null; }
            cache.remove(k);
            cache.put(k, new Entry(c, millis.getAsLong()));
            done++;
        }
        while (cache.size() > maxColumns) {
            Iterator<Map.Entry<Key, Entry>> oldest = cache.entrySet().iterator();
            oldest.next();
            oldest.remove();
        }
        if (done > 0) {
            generation++;
            lastKey = null;
            lastEntry = null;
        }
        return done;
    }

    void clear() {
        cache.clear();
        queue.clear();
        lastKey = null;
        lastEntry = null;
    }
}
