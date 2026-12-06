package Vystorm.vystorm_core.packet.view;

import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core.packet.internal.wire.*;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContentLayerTest {
    final UUID world = UUID.randomUUID();
    final PacketViewTesting.Bench bench = PacketViewTesting.bench(new WireStates(new boolean[1000], new boolean[1000]), false).world(world, -64, 4);
    final ViewerRef viewer = bench.viewer(UUID.randomUUID(), "test", world);
    static class Paint implements ChunkLayer {
        public boolean interested(ViewerRef v, UUID w, int x, int z) { return true; }
        public void apply(ViewerRef v, ChunkEdit c) { c.section(0).fill(Cells.ALL, 33); }
        public int replace(ViewerRef v, UUID w, int x, int y, int z, int wire) { return wire == 7 ? 33 : wire; }
    }
    void register() { bench.layer(null, LayerSpec.builder("test:paint").content().build(), new Paint()); }
    byte[] chunk() { return WireFixtures.chunk(0, 0, WireFixtures.world(4, 1), WireFixtures.tables(), -64); }
    @Test void contentRegistrationAllowed() { register(); }
    @Test void contentLayerReplacesChunkCellWithoutHiding() {
        register();
        byte[] before = chunk(), after = bench.rewrite(viewer, "chunk", before, world);
        ChunkPacket p = ChunkPacket.parse(before, 2, false), q = ChunkPacket.parse(after, 2, false);
        assertEquals(33, q.index(4).uniform(0));
        assertEquals(p.blockEntities.size(), q.blockEntities.size());
        assertArrayEquals(Arrays.copyOfRange(before,p.light.start,p.light.end), Arrays.copyOfRange(after,q.light.start,q.light.end));
    }
    @Test void maskStillHidesAfterContent() {
        register();
        bench.layer(null, LayerSpec.builder("test:mask").mask().build(), new Paint() {
            public void apply(ViewerRef v, ChunkEdit c) { c.section(0).fill(Cells.ALL, 2); }
        });
        ChunkPacket out = ChunkPacket.parse(bench.rewrite(viewer, "chunk", chunk(), world), 2, false);
        assertEquals(2, out.index(4).uniform(0));
        assertTrue(out.blockEntities.stream().noneMatch(be -> be.y() == -59));
    }
    @Test void contentLayerReplacesSingleBlockUpdate() {
        register();
        assertEquals(33, bench.blockUpdate(viewer, world, -1, 0, 33, 7));
        assertEquals(0, bench.blockUpdate(viewer, world, -1, 0, 33, 0));
    }
    @Test void failingContentRollsBackItsChangesAndStillRunsMask() {
        register();
        bench.layer(null, LayerSpec.builder("test:broken").content().build(), new Paint() {
            public void apply(ViewerRef v, ChunkEdit c) {
                c.set(0, -64, 0, 40);
                c.set(1, -32, 0, 40);
                throw new IllegalStateException("after first writes");
            }
        });
        bench.layer(null, LayerSpec.builder("test:mask").mask().build(), new Paint() {
            public void apply(ViewerRef v, ChunkEdit c) { c.set(1, -32, 0, 2); }
        });
        byte[] out = bench.rewrite(viewer, "chunk", chunk(), world);
        var index = ChunkPacket.parse(out, 2, false).index(4);
        assertEquals(33, index.ids(0)[0]);
        assertEquals(2, index.ids(2)[1]);
        assertEquals(1, bench.counter("chunk.cellsHidden"));
    }

    @Test void maskCanReplaceVisibleUpdatesAndStillSuppressHiddenUpdates() {
        register();
        bench.layer(null, LayerSpec.builder("test:mask").mask().build(), new Paint() {
            public boolean hides(ViewerRef v, UUID w, int x, int y, int z) { return x < 0; }
            public int replace(ViewerRef v, UUID w, int x, int y, int z, int wire) { return wire == 33 ? 8 : wire; }
        });
        assertEquals(8, bench.blockUpdate(viewer, world, 1, 0, 0, 7));
        assertEquals(-1, bench.blockUpdate(viewer, world, -1, 0, 0, 7));
    }

    @Test void contentLayerReplacesSectionUpdateCells() {
        register();
        Bytes.Writer w = new Bytes.Writer(64);
        w.varint(1); w.s64(0); w.varint(2); w.varlong(7 << 12 | 90); w.varlong(92);
        long[] entries = SmallPackets.SectionUpdate.parse(bench.rewrite(viewer,"section",w.done(),world),1).entries();
        assertArrayEquals(new long[]{33 << 12 | 90, 92}, entries);
    }
}
