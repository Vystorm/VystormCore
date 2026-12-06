package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.packet.looks.*;
import Vystorm.vystorm_core.packet.view.*;
import java.util.*;
import java.util.function.Predicate;

/** Snapshot published on registration. No Bukkit or world access on the packet path. */
public final class LooksLayer implements ChunkLayer {
    public static final String ID = "core:block-looks";
    /**
     * How a claimed look is shown. {@code noPack}: wire id for viewers without the pack, -1 = the real block.
     * {@code shape}: non-null for shaped looks (per real state).
     */
    public record Resolved(int noPack, ShapeMap shape) {
        public static final Resolved REAL = new Resolved(-1, null);
    }
    private record Snapshot(Map<String,BlockLook> active, int[] fallback, List<LookSource> sources,
            Map<String,Resolved> resolved, Predicate<UUID> pack) {}
    private static final Predicate<UUID> EVERYONE = id -> true;
    private volatile Snapshot current;
    private final Runnable onStopped;

    public LooksLayer(Map<String,BlockLook> active, int[] fallback, List<LookSource> sources) {
        this(active, fallback, sources, () -> {});
    }
    LooksLayer(Map<String,BlockLook> active, int[] fallback, List<LookSource> sources, Runnable onStopped) {
        this.onStopped = onStopped;
        update(active, fallback, sources);
    }
    @Override public void stopped(String why) { onStopped.run(); }

    void update(Map<String,BlockLook> active, int[] fallback, List<LookSource> sources) {
        update(active, fallback, sources, Map.of(), EVERYONE);
    }
    /** {@code pack} answers on Netty threads whether a viewer id has the look models (null viewers count as yes). */
    public void update(Map<String,BlockLook> active, int[] fallback, List<LookSource> sources,
            Map<String,Resolved> resolved, Predicate<UUID> pack) {
        current = new Snapshot(Map.copyOf(active), fallback.clone(), List.copyOf(sources), Map.copyOf(resolved), pack);
    }
    @Override public boolean interested(ViewerRef viewer, UUID world, int cx, int cz) {
        return !current.active.isEmpty();
    }
    private static LookViewer viewer(Snapshot s, ViewerRef v) {
        return new LookViewer(v, v == null || s.pack.test(v.id()));
    }
    private static short[] section(LookSource source, LookViewer viewer, UUID world, int cx, int sy, int cz) {
        try {
            short[] indices = source.section(viewer, world, cx, sy, cz);
            if (indices != null && indices.length != 4096) throw new IllegalArgumentException("Expected 4096 look indices");
            return indices;
        } catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("BlockLooks", source.getClass().getName(), "section", failure);
            return null;
        }
    }
    private static int custom(Snapshot s, LookSource source, LookViewer viewer, short index, int real) {
        if (index == 0) return -1;
        try {
            int key = Short.toUnsignedInt(index);
            BlockLook look = source.byIndex(viewer, key);
            if (look == null || !look.equals(s.active.get(look.key()))) return -1;
            if (!source.carrier(key, real)) return real;
            Resolved r = s.resolved.get(look.key());
            if (r == null) return look.wireId();
            if (r.shape != null) return r.shape.shown(real, viewer.pack());
            return viewer.pack() ? look.wireId() : r.noPack;
        } catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("BlockLooks", source.getClass().getName(), "resolve look", failure);
        }
        return -1;
    }
    @Override public int replace(ViewerRef v, UUID world, int x, int y, int z, int wire) {
        return replace(v, world, x, y, z, wire, wire);
    }
    public int replace(ViewerRef v, UUID world, int x, int y, int z, int wire, int real) {
        Snapshot s = current;
        LookViewer viewer = viewer(s, v);
        int cell = (y & 15) << 8 | (z & 15) << 4 | (x & 15);
        for (LookSource source : s.sources) {
            short[] indices = section(source, viewer, world, x >> 4, y >> 4, z >> 4);
            if (indices == null) continue;
            int id = custom(s, source, viewer, indices[cell], real);
            if (id >= 0) return id;
        }
        return s.fallback[wire];
    }
    @Override public void apply(ViewerRef v, ChunkEdit chunk) {
        Snapshot s = current;
        LookViewer viewer = viewer(s, v);
        for (int i = 0; i < chunk.sections(); i++) {
            SectionEdit section = chunk.section(i);
            int uniform = section.uniform();
            boolean needsRemap = section instanceof Vystorm.vystorm_core.packet.internal.view.ChunkEditImpl.Section encoded
                    ? encoded.needsRemap(s.fallback) : uniform < 0 || s.fallback[uniform] != uniform;
            if (needsRemap) {
                for (int k = 0; k < 4096; k++) {
                    int real = section.real(k);
                    if (s.fallback[real] != real) section.set(k, s.fallback[real]);
                }
            }
            // First registered source wins, matching the single-update short circuit.
            for (int j = s.sources.size() - 1; j >= 0; j--) {
                LookSource source = s.sources.get(j);
                short[] indices = section(source, viewer, chunk.world(), chunk.chunkX(), (chunk.minY() >> 4) + i, chunk.chunkZ());
                if (indices == null) continue;
                for (int k = 0; k < 4096; k++) {
                    if (indices[k] == 0) continue;
                    int id = custom(s, source, viewer, indices[k], section.real(k));
                    if (id >= 0 && section.get(k) != id) section.set(k, id);
                }
            }
        }
    }
}
