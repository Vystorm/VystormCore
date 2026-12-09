package Vystorm.vystorm_core.packet.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import Vystorm.vystorm_core.packet.internal.wire.BiomeLayout;
import Vystorm.vystorm_core.packet.internal.wire.Bytes;
import Vystorm.vystorm_core.packet.internal.wire.SectionCodec;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * 26.4 stores one biome per block: 4096 cells per section, palettes up to 8 bits (linear 1-4, hash map 5-8), wider than
 * the global biome ids (7 bits for about 65 biomes). The wire format is taken from the 26.4 client's
 * {@code PalettedContainer.read}: bits byte, palette (varint size + ids) for 1..8 bits, then 4096 packed values.
 */
class BiomePaletteCodecBlockLayoutTest {
    private static final BiomeLayout BLOCK = BiomeLayout.BLOCK;

    @Test
    void givenSingleValueSectionsWhenRemappingPerBlockThenEveryCellIsVisitedOnce() {
        byte[] input = concat(singleton(5), singleton(9));
        int[] seen = new int[2 * 4096];
        Arrays.fill(seen, -1);
        BiomePaletteCodec.remapCells(input, 7, BLOCK, (cell, id) -> { seen[cell] = id; return id; });
        for (int i = 0; i < 4096; i++) assertEquals(5, seen[i]);
        for (int i = 4096; i < 8192; i++) assertEquals(9, seen[i]);
    }

    @Test
    void givenSevenBitPaletteWiderThanGlobalIdsWhenRemappingThenItIsReadAsPalette() {
        // 100 distinct ids need 7 palette bits; the global width is also 7: must still be read as a palette (26.4 hash map)
        int[] values = new int[4096];
        for (int i = 0; i < values.length; i++) values[i] = i % 100;
        byte[] input = palette(values, 7, 100);
        int[] decoded = new int[4096];
        BiomePaletteCodec.remapCells(input, 7, BLOCK, (cell, id) -> { decoded[cell] = id; return id; });
        int[] expected = new int[4096];
        for (int i = 0; i < 4096; i++) expected[i] = i % 100;
        assertArrayEquals(expected, decoded);
    }

    @Test
    void givenPerBlockOverrideWhenRemappingThenOnlyThatBlockChangesAndOutputStaysParsable() {
        byte[] input = singleton(3);
        int target = (5 << 8) | (2 << 4) | 7; // y 5, z 2, x 7
        byte[] result = BiomePaletteCodec.remapCells(input, 7, BLOCK, (cell, id) -> cell == target ? 11 : id);
        int[] decoded = new int[4096];
        BiomePaletteCodec.remapCells(result, 7, BLOCK, (cell, id) -> { decoded[cell] = id; return id; });
        for (int i = 0; i < 4096; i++) assertEquals(i == target ? 11 : 3, decoded[i], "cell " + i);
        // the packet view's section parser skips exactly this container
        Bytes.Reader r = new Bytes.Reader(result, 0);
        assertEquals(1, SectionCodec.skip(r, BLOCK.entries(), BLOCK.maxIndirect()));
        assertEquals(0, r.remaining());
    }

    @Test
    void givenManyIdsWhenWritingThenUsesSmallestPaletteNotGlobal() {
        int[] values = new int[4096];
        for (int i = 0; i < values.length; i++) values[i] = i % 40;
        byte[] result = BiomePaletteCodec.remapBiomes(palette(values, 6, 40), 7, 7, BLOCK, id -> id);
        assertEquals(6, result[0] & 0xff, "40 ids -> 6-bit palette");
    }

    @Test
    void givenQuartContainerWhenReadWithBlockLayoutThenRejected() {
        // a 64-entry container is too short for 4096 cells: never silently accepted
        byte[] quart = palette(new int[] {1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2,
                1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2, 1, 2}, 1, 2);
        assertThrows(IllegalArgumentException.class, () -> BiomePaletteCodec.remapCells(quart, 7, BLOCK, (cell, id) -> id));
    }

    @Test
    void givenLayoutsThenGeometryMatchesTheServerStrategies() {
        assertEquals(64, BiomeLayout.QUART.entries());
        assertEquals(4, BiomeLayout.QUART.cellSize());
        assertEquals(4096, BiomeLayout.BLOCK.entries());
        assertEquals(1, BiomeLayout.BLOCK.cellSize());
        assertThrows(IllegalArgumentException.class, () -> new BiomeLayout(100, 3, 4));
        assertEquals(BiomeLayout.QUART, BiomeLayout.current(), "outside a server the 26.2/26.3 layout applies");
    }

    private static byte[] singleton(int id) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0);
        varInt(out, id);
        return out.toByteArray();
    }

    /** A palette container: ids are given as values (palette = 0..size-1 mapped to themselves). */
    private static byte[] palette(int[] values, int bits, int size) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bits);
        varInt(out, size);
        for (int i = 0; i < size; i++) varInt(out, i);
        int perLong = 64 / bits, longs = (values.length + perLong - 1) / perLong;
        for (int w = 0; w < longs; w++) {
            long packed = 0;
            for (int s = 0; s < perLong; s++) {
                int i = w * perLong + s;
                if (i >= values.length) break;
                packed |= (long) values[i] << (s * bits);
            }
            for (int shift = 56; shift >= 0; shift -= 8) out.write((int) (packed >>> shift) & 0xff);
        }
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void varInt(ByteArrayOutputStream out, int value) {
        while ((value & ~0x7f) != 0) { out.write((value & 0x7f) | 0x80); value >>>= 7; }
        out.write(value);
    }
}
