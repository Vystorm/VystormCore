package Vystorm.vystorm_core.packet.looks;

import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core.packet.internal.looks.LooksLayer;
import Vystorm.vystorm_core.packet.view.PacketViewTesting;
import Vystorm.vystorm_core.packet.view.WireStates;
import Vystorm.vystorm_core.packet.view.LayerSpec;
import Vystorm.vystorm_core.packet.internal.wire.WireFixtures;
import Vystorm.vystorm_core.packet.internal.wire.ChunkPacket;
import Vystorm.vystorm_core.packet.view.ChunkLayer;
import Vystorm.vystorm_core.packet.view.ChunkEdit;
import Vystorm.vystorm_core.packet.view.ViewerRef;
import java.util.*;
import org.junit.jupiter.api.Test;

class LooksLayerTest {
    final BlockLook look = new BlockLook("a:test", LookFamily.NOTE_BLOCK, 2, "note");
    final UUID world = UUID.randomUUID();
    LooksLayer layer(List<LookSource> sources) {
        return new LooksLayer(Map.of(look.key(), look), new int[]{0,1,1,3}, sources);
    }
    @Test void realNoteBlockShownAsDefault() {
        assertEquals(1,layer(List.of()).replace(null, world, -1, -3, 5, 2));
    }
    @Test void customCellShownAsLook() {
        LookSource source = new LookSource() {
            public short[] section(UUID w,int x,int y,int z) {
                assertEquals(-1,x); assertEquals(-1,y); assertEquals(0,z);
                short[] cells = new short[4096]; cells[13 << 8 | 5 << 4 | 15] = (short) 50000; return cells;
            }
            public BlockLook byIndex(int i) { assertEquals(50000,i); return look; }
        };
        assertEquals(2,layer(List.of(source)).replace(null,world,-1,-3,5,3));
    }
    @Test void chunkAndUpdateAgreeForMarkedAndOrdinaryCells() {
        var bench = PacketViewTesting.bench(
                new WireStates(new boolean[1000], new boolean[1000]), false).world(world, -64, 4);
        LookSource source = new LookSource() {
            public short[] section(UUID w, int x, int y, int z) {
                if (y != -4) return null;
                short[] cells = new short[4096];
                cells[1] = cells[2] = 1;
                return cells;
            }
            public BlockLook byIndex(int i) { return look; }
            public boolean carrier(int i, int real) { return i == 1 && real == 7; }
        };
        int[] fallback = java.util.stream.IntStream.range(0,1000).toArray();
        fallback[2] = 1;
        // An earlier content layer changes the shown states at both marked cells.
        // Eligibility still follows the original state in each of the three packet paths.
        bench.layer(null, LayerSpec.builder("test:earlier").content().priority(-1).build(),
                new ChunkLayer() {
                    public boolean interested(ViewerRef v, UUID w, int x, int z) { return true; }
                    public void apply(ViewerRef v, ChunkEdit chunk) {
                        chunk.section(0).set(1, 9);
                        chunk.section(0).set(2, 7);
                    }
                    public int replace(ViewerRef v, UUID w, int x, int y, int z, int wire) {
                        return x == 1 ? 9 : x == 2 ? 7 : wire;
                    }
                });
        bench.layer(null, LayerSpec.builder("core:block-looks").content().shared().build(),
                new LooksLayer(Map.of(look.key(),look), fallback, List.of(source)));
        var viewer = bench.viewer(UUID.randomUUID(), "test", world);
        var ids = WireFixtures.world(4, 1);
        ids[0][0] = 2;
        ids[0][1] = 7;
        ids[0][2] = 9;
        var packet = WireFixtures.chunk(0, 0, ids,
                WireFixtures.tables(), -64);
        var shown = ChunkPacket.parse(
                bench.rewrite(viewer, "chunk", packet, world), 2, false).index(4).ids(0);
        assertEquals(1, shown[0]);
        assertEquals(2, shown[1]);
        assertEquals(9, shown[2]);
        var section = new Vystorm.vystorm_core.packet.internal.wire.Bytes.Writer(32);
        section.varint(1);
        section.s64(0xffffc);
        section.varint(3);
        for (int x = 0; x < 3; x++) section.varlong((ids[0][x] << 12) | (x << 8));
        var entries = Vystorm.vystorm_core.packet.internal.wire.SmallPackets.SectionUpdate.parse(
                bench.rewrite(viewer, "section", section.done(), world), 1).entries();
        for (int x = 0; x < 3; x++) assertEquals(shown[x], entries[x] >>> 12);
        for (int x = 0; x < 3; x++) assertEquals(shown[x], bench.blockUpdate(viewer, world, x, -64, 0, ids[0][x]));
    }
    @Test void noSourceNoInterest() {
        var idle = new LooksLayer(Map.of(), new int[]{0,1}, List.of());
        assertFalse(idle.interested(null,world,0,0));
        assertTrue(layer(List.of()).interested(null,world,0,0), "real claimed states need normalization in unmarked chunks");
    }
}
