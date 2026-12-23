package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.MapColors;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.html.internal.TileFormats;

/**
 * Decodes HTML screen tiles exactly as Core's pack fragment shader must: the specification of the GLSL in
 * screens/text.fsh. Input: the canvas bytes of a MAP widget (127 visible rows per tile); output: the RGB the player
 * sees for every canvas pixel.
 */
final class ShaderReferenceDecoder {
    private static final MapColors COLOURS = MapColors.table();

    /** RGB per canvas pixel ({@code grid.pixelWidth() x grid.pixelHeight()}). */
    static int[] decode(byte[] canvas, ScreenWidget.MapGrid grid) {
        int w = grid.pixelWidth(), h = grid.pixelHeight();
        int[] out = new int[w * h];
        for (int ty = 0; ty < grid.rows(); ty++)
            for (int tx = 0; tx < grid.columns(); tx++)
                decodeTile(canvas, w, tx * 128, ty * 127, out);
        return out;
    }

    private static void decodeTile(byte[] canvas, int w, int x0, int y0, int[] out) {
        int signature = 0;
        for (int i = 0; i < 16; i++) {
            byte b = canvas[y0 * w + x0 + i];
            int bit = b == TileFormats.BIT_ONE ? 1 : b == TileFormats.BIT_ZERO ? 0 : -1;
            if (bit < 0) { signature = -1; break; }
            signature = signature << 1 | bit;
        }
        for (int y = 0; y < 127; y++) for (int x = 0; x < 128; x++) {
            int at = (y0 + y) * w + x0 + x;
            out[at] = COLOURS.rgb(canvas[at]);
        }
        if (signature == TileFormats.SIG_PALETTE) {
            int[] table = new int[TileFormats.TABLE_SIZE];
            for (int e = 0; e < table.length; e++) {
                int rgb = 0;
                for (int k = 0; k < 4; k++) {
                    int p = 16 + e * 4 + k;
                    rgb = rgb << 6 | index(canvas[(y0 + p / 128) * w + x0 + p % 128]);
                }
                table[e] = rgb;
            }
            for (int y = TileFormats.PALETTE_ROWS; y < 127; y++) for (int x = 0; x < 128; x++) {
                int at = (y0 + y) * w + x0 + x;
                out[at] = table[index(canvas[at])];
            }
        } else if (signature == TileFormats.SIG_TRUECOLOR) {
            for (int y = 1; y < 127; y++) for (int x = 0; x < 128; x += 2) {
                int at = (y0 + y) * w + x0 + x;
                int v = index(canvas[at]) * 244 + index(canvas[at + 1]);
                int rgb = TileFormats.rgb555(v);
                out[at] = rgb;
                out[at + 1] = rgb;
            }
        }
    }

    private static int index(byte b) { return TileFormats.sortedIndex(b); }
}
