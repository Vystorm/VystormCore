package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.MapColors;
import Vystorm.vystorm_core.screen.ScreenWidget;

import java.awt.image.BufferedImage;

/**
 * Colour mode {@code map}: every image pixel becomes the nearest of the 244 Minecraft map colours, with
 * Floyd-Steinberg dithering so gradients and pictures keep their overall brightness. What players without Core's pack
 * always get, and what the shader leaves untouched.
 */
public final class MapModeEncoder implements TileEncoder {
    private static final MapColors COLOURS = MapColors.table();
    /** Nearest map colour for every colour at 6 bits per channel, built once (the full search is 244 steps per pixel). */
    private static volatile byte[] lut;
    /** The 244 map colours themselves, so exact matches never go through the coarser table. */
    private static final java.util.Map<Integer, Byte> EXACT = new java.util.HashMap<>();

    static {
        for (int b = 0; b < 256; b++) if (COLOURS.visible((byte) b)) EXACT.putIfAbsent(COLOURS.rgb((byte) b) & 0xFFFFFF, (byte) b);
    }

    static byte nearest(int r, int g, int b) {
        Byte exact = EXACT.get(r << 16 | g << 8 | b);
        if (exact != null) return exact;
        byte[] table = lut;
        if (table == null) {
            table = new byte[64 * 64 * 64];
            for (int i = 0; i < table.length; i++)
                table[i] = COLOURS.nearest((i >> 12) * 4 + 2, (i >> 6 & 63) * 4 + 2, (i & 63) * 4 + 2);
            lut = table;
        }
        return table[(r >> 2) << 12 | (g >> 2) << 6 | (b >> 2)];
    }

    @Override public String id() { return "map"; }
    @Override public int visibleRowsPerTile() { return ScreenWidget.MapGrid.TILE_HEIGHT; }
    @Override public int pixelsPerTileWidth() { return ScreenWidget.MapGrid.TILE_WIDTH; }

    @Override
    public byte[] encode(BufferedImage window, ScreenWidget.MapGrid grid) {
        int w = grid.pixelWidth(), h = grid.pixelHeight();
        if (window.getWidth() != w || window.getHeight() != h)
            throw new IllegalArgumentException("window " + window.getWidth() + "x" + window.getHeight() + ", expected " + w + "x" + h);
        int[] rgb = window.getRGB(0, 0, w, h, null, 0, w);
        float[] r = new float[w * h], g = new float[w * h], b = new float[w * h];
        for (int i = 0; i < rgb.length; i++) { r[i] = rgb[i] >> 16 & 0xFF; g[i] = rgb[i] >> 8 & 0xFF; b[i] = rgb[i] & 0xFF; }
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int cr = clamp(r[i]), cg = clamp(g[i]), cb = clamp(b[i]);
                byte colour = nearest(cr, cg, cb);
                out[i] = colour;
                int got = COLOURS.rgb(colour);
                float er = cr - (got >> 16 & 0xFF), eg = cg - (got >> 8 & 0xFF), eb = cb - (got & 0xFF);
                spread(r, g, b, w, h, x + 1, y, er, eg, eb, 7 / 16f);
                spread(r, g, b, w, h, x - 1, y + 1, er, eg, eb, 3 / 16f);
                spread(r, g, b, w, h, x, y + 1, er, eg, eb, 5 / 16f);
                spread(r, g, b, w, h, x + 1, y + 1, er, eg, eb, 1 / 16f);
            }
        }
        return out;
    }

    private static void spread(float[] r, float[] g, float[] b, int w, int h, int x, int y, float er, float eg, float eb, float k) {
        if (x < 0 || x >= w || y >= h) return;
        int i = y * w + x;
        r[i] += er * k; g[i] += eg * k; b[i] += eb * k;
    }

    private static int clamp(float v) { return v < 0 ? 0 : v > 255 ? 255 : Math.round(v); }
}
