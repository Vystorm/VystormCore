package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.MapColors;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenMapCodec;

import java.util.Arrays;

/**
 * The tile formats Core's pack shader decodes for HTML screens. A tile in {@code palette} or {@code truecolor} mode
 * starts its first visible row with a 16-pixel signature (bits: snow = 1, black = 0, as in the map header); tiles
 * without it are plain map colours. Map colours are read as an index 0..243 in ascending packed-RGB order of the 244
 * visible map colours ({@link #sortedRgb}), which the shader finds by binary search over the same constant table.
 */
public final class TileFormats {
    public static final byte BIT_ONE = ScreenMapCodec.BIT_ONE, BIT_ZERO = ScreenMapCodec.BIT_ZERO;
    public static final int SIG_PALETTE = 0x5A3C, SIG_TRUECOLOR = 0x3CA5;
    /** Entries in a palette tile's colour table (one per map colour index). */
    public static final int TABLE_SIZE = MapColors.VISIBLE;
    /** Rows of a palette tile used by signature and table (16 + 244 x 4 = 992 pixels). */
    public static final int PALETTE_ROWS = 8;

    public enum Mode { MAP, PALETTE, TRUECOLOR }

    private static final int[] SORTED_RGB = new int[TABLE_SIZE];
    private static final byte[] SORTED_BYTE = new byte[TABLE_SIZE];
    private static final int[] INDEX_OF_BYTE = new int[256];

    static {
        MapColors colours = MapColors.table();
        long[] packed = new long[TABLE_SIZE];
        int n = 0;
        for (int b = 0; b < 256; b++) if (colours.visible((byte) b)) packed[n++] = ((long) (colours.rgb((byte) b) & 0xFFFFFF) << 8) | b;
        if (n != TABLE_SIZE) throw new IllegalStateException("map colour table has " + n + " visible colours");
        Arrays.sort(packed);
        Arrays.fill(INDEX_OF_BYTE, 0);
        for (int i = 0; i < TABLE_SIZE; i++) {
            SORTED_RGB[i] = (int) (packed[i] >>> 8);
            SORTED_BYTE[i] = (byte) (packed[i] & 0xFF);
            INDEX_OF_BYTE[SORTED_BYTE[i] & 0xFF] = i;
        }
    }

    private TileFormats() { }

    public static int sortedRgb(int index) { return SORTED_RGB[index]; }
    public static byte sortedByte(int index) { return SORTED_BYTE[index]; }
    /** Index of a visible map colour byte in sorted-RGB order (invisible bytes give 0). */
    public static int sortedIndex(byte colour) { return INDEX_OF_BYTE[colour & 0xFF]; }

    /** RGB555 value {@code v} (0..32767) back to RGB, each channel at the middle of its step (error at most 4). */
    public static int rgb555(int v) {
        int r = (v >> 10 & 31) * 8 + 4, g = (v >> 5 & 31) * 8 + 4, b = (v & 31) * 8 + 4;
        return Math.min(255, r) << 16 | Math.min(255, g) << 8 | Math.min(255, b);
    }

    public static int to555(int rgb) { return (rgb >> 19 & 31) << 10 | (rgb >> 11 & 31) << 5 | (rgb >> 3 & 31); }

    static void writeSignature(byte[] canvas, int width, int x0, int y0, int signature) {
        for (int i = 0; i < 16; i++) canvas[y0 * width + x0 + i] = (signature >> (15 - i) & 1) == 1 ? BIT_ONE : BIT_ZERO;
    }

    /** The mode of tile {@code (tileX, tileY)} of a canvas, read from its signature. */
    public static Mode modeOf(byte[] canvas, ScreenWidget.MapGrid grid, int tileX, int tileY) {
        int width = grid.pixelWidth(), x0 = tileX * ScreenWidget.MapGrid.TILE_WIDTH, y0 = tileY * ScreenWidget.MapGrid.TILE_HEIGHT;
        int signature = 0;
        for (int i = 0; i < 16; i++) {
            byte b = canvas[y0 * width + x0 + i];
            if (b != BIT_ONE && b != BIT_ZERO) return Mode.MAP;
            signature = signature << 1 | (b == BIT_ONE ? 1 : 0);
        }
        return signature == SIG_PALETTE ? Mode.PALETTE : signature == SIG_TRUECOLOR ? Mode.TRUECOLOR : Mode.MAP;
    }

    static void checkSize(java.awt.image.BufferedImage window, TileEncoder encoder, ScreenWidget.MapGrid grid) {
        int[] size = encoder.windowSize(grid);
        if (window.getWidth() != size[0] || window.getHeight() != size[1])
            throw new IllegalArgumentException("window " + window.getWidth() + "x" + window.getHeight() + ", expected " + size[0] + "x" + size[1]);
    }
}
