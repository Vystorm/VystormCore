package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Colour mode {@code palette}: every tile carries its own table of up to 244 true colours (rows 0..7: 16-pixel
 * signature, then 244 entries of 4 pixels x 6 bits = RGB888) and its image pixels are indexes into that table.
 * Tiles with at most 244 distinct colours (menus) come out exact; others use a median-cut table.
 */
public final class PaletteEncoder implements TileEncoder {
    @Override public String id() { return "palette"; }
    @Override public int visibleRowsPerTile() { return ScreenWidget.MapGrid.TILE_HEIGHT - TileFormats.PALETTE_ROWS; }
    @Override public int pixelsPerTileWidth() { return ScreenWidget.MapGrid.TILE_WIDTH; }

    @Override
    public byte[] encode(BufferedImage window, ScreenWidget.MapGrid grid) {
        TileFormats.checkSize(window, this, grid);
        int width = grid.pixelWidth(), rows = visibleRowsPerTile(), cols = pixelsPerTileWidth();
        byte[] canvas = new byte[width * grid.pixelHeight()];
        Arrays.fill(canvas, TileFormats.sortedByte(0));
        for (int ty = 0; ty < grid.rows(); ty++) {
            for (int tx = 0; tx < grid.columns(); tx++) {
                int[] pixels = window.getRGB(tx * cols, ty * rows, cols, rows, null, 0, cols);
                for (int i = 0; i < pixels.length; i++) pixels[i] &= 0xFFFFFF;
                int[] table = table(pixels);
                int x0 = tx * ScreenWidget.MapGrid.TILE_WIDTH, y0 = ty * ScreenWidget.MapGrid.TILE_HEIGHT;
                TileFormats.writeSignature(canvas, width, x0, y0, TileFormats.SIG_PALETTE);
                for (int e = 0; e < TileFormats.TABLE_SIZE; e++) {
                    int rgb = e < table.length ? table[e] : 0;
                    for (int k = 0; k < 4; k++) {
                        int p = 16 + e * 4 + k;
                        canvas[(y0 + p / 128) * width + x0 + p % 128] = TileFormats.sortedByte(rgb >> (18 - 6 * k) & 63);
                    }
                }
                Map<Integer, Integer> nearest = new HashMap<>();
                for (int i = 0; i < table.length; i++) nearest.putIfAbsent(table[i], i);
                for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
                    int rgb = pixels[y * cols + x];
                    int index = nearest.computeIfAbsent(rgb, c -> closest(table, c));
                    canvas[(y0 + TileFormats.PALETTE_ROWS + y) * width + x0 + x] = TileFormats.sortedByte(index);
                }
            }
        }
        return canvas;
    }

    /** The tile's colours when there are at most 244, else a 244-colour median-cut table. */
    static int[] table(int[] pixels) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (int rgb : pixels) counts.merge(rgb, 1, Integer::sum);
        if (counts.size() <= TileFormats.TABLE_SIZE) return counts.keySet().stream().mapToInt(Integer::intValue).toArray();
        List<int[]> colours = new ArrayList<>();
        counts.forEach((rgb, count) -> colours.add(new int[] { rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, count }));
        List<List<int[]>> boxes = new ArrayList<>();
        boxes.add(colours);
        while (boxes.size() < TileFormats.TABLE_SIZE) {
            int best = -1, bestRange = 0, bestAxis = 0;
            for (int b = 0; b < boxes.size(); b++) {
                List<int[]> box = boxes.get(b);
                if (box.size() < 2) continue;
                for (int axis = 0; axis < 3; axis++) {
                    int min = 255, max = 0;
                    for (int[] c : box) { min = Math.min(min, c[axis]); max = Math.max(max, c[axis]); }
                    if (max - min > bestRange) { bestRange = max - min; best = b; bestAxis = axis; }
                }
            }
            if (best < 0) break;
            List<int[]> box = boxes.remove(best);
            int axis = bestAxis;
            box.sort((p, q) -> Integer.compare(p[axis], q[axis]));
            long total = 0, half = 0;
            for (int[] c : box) total += c[3];
            int split = 1;
            for (int i = 0; i < box.size() - 1; i++) { half += box.get(i)[3]; if (half * 2 >= total) { split = i + 1; break; } }
            boxes.add(new ArrayList<>(box.subList(0, split)));
            boxes.add(new ArrayList<>(box.subList(split, box.size())));
        }
        int[] table = new int[boxes.size()];
        for (int b = 0; b < boxes.size(); b++) {
            long r = 0, g = 0, bl = 0, n = 0;
            for (int[] c : boxes.get(b)) { r += (long) c[0] * c[3]; g += (long) c[1] * c[3]; bl += (long) c[2] * c[3]; n += c[3]; }
            table[b] = (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (bl / n);
        }
        return table;
    }

    private static int closest(int[] table, int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, best = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < table.length; i++) {
            int dr = r - (table[i] >> 16 & 255), dg = g - (table[i] >> 8 & 255), db = b - (table[i] & 255);
            long distance = 2L * dr * dr + 4L * dg * dg + 3L * db * db;
            if (distance < bestDistance) { bestDistance = distance; best = i; }
        }
        return best;
    }
}
