package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.html.internal.MapModeEncoder;
import Vystorm.vystorm_core.screen.html.internal.PaletteEncoder;
import Vystorm.vystorm_core.screen.html.internal.TileEncoder;
import Vystorm.vystorm_core.screen.html.internal.TileFormats;
import Vystorm.vystorm_core.screen.html.internal.TrueColorEncoder;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ColourEncodersTest {
    private static final ScreenWidget.MapGrid GRID = new ScreenWidget.MapGrid(2, 2);

    private static BufferedImage image(TileEncoder encoder, java.util.function.IntBinaryOperator rgb) {
        int[] size = encoder.windowSize(GRID);
        BufferedImage image = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size[1]; y++) for (int x = 0; x < size[0]; x++) image.setRGB(x, y, rgb.applyAsInt(x, y));
        return image;
    }

    /** RGB the player sees at window pixel (x, y), via the reference decoder. */
    private static int seen(int[] decoded, TileEncoder encoder, int x, int y) {
        int tileX = x / encoder.pixelsPerTileWidth(), inX = x % encoder.pixelsPerTileWidth();
        int tileY = y / encoder.visibleRowsPerTile(), inY = y % encoder.visibleRowsPerTile();
        int canvasX = tileX * 128 + inX * (128 / encoder.pixelsPerTileWidth());
        int canvasY = tileY * 127 + (127 - encoder.visibleRowsPerTile()) + inY;
        return decoded[canvasY * GRID.pixelWidth() + canvasX] & 0xFFFFFF;
    }

    @Test
    void sortedTableHas244DistinctEntries() {
        assertEquals(244, TileFormats.TABLE_SIZE);
        var seen = new HashSet<Integer>();
        for (int i = 0; i < 244; i++) {
            assertEquals(i, TileFormats.sortedIndex(TileFormats.sortedByte(i)));
            assertTrue(seen.add(TileFormats.sortedRgb(i)));
            if (i > 0) assertTrue(TileFormats.sortedRgb(i) > TileFormats.sortedRgb(i - 1), "ascending");
        }
    }

    @Test
    void geometryPerMode() {
        assertEquals(119, new PaletteEncoder().visibleRowsPerTile());
        assertEquals(128, new PaletteEncoder().pixelsPerTileWidth());
        assertEquals(126, new TrueColorEncoder().visibleRowsPerTile());
        assertEquals(64, new TrueColorEncoder().pixelsPerTileWidth());
    }

    @Test
    void paletteRoundTripFlatUiExact() {
        PaletteEncoder encoder = new PaletteEncoder();
        int[] ui = {0x1E2230, 0xF5C542, 0x3A9D4B, 0xE8E8F0, 0x7FC8FF, 0x555A70, 0xFFFFFF, 0x000000, 0x123456};
        BufferedImage image = image(encoder, (x, y) -> ui[(x / 7 + y / 5) % ui.length]);
        int[] decoded = ShaderReferenceDecoder.decode(encoder.encode(image, GRID), GRID);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
            assertEquals(image.getRGB(x, y) & 0xFFFFFF, seen(decoded, encoder, x, y), "pixel " + x + "," + y);
    }

    @Test
    void paletteRoundTripPhotoClose() {
        PaletteEncoder encoder = new PaletteEncoder();
        Random random = new Random(7);
        BufferedImage image = image(encoder, (x, y) -> {
            int r = Math.min(255, x + random.nextInt(12)), g = Math.min(255, y * 2 + random.nextInt(12)), b = (x * y) % 256;
            return r << 16 | g << 8 | b;
        });
        int[] decoded = ShaderReferenceDecoder.decode(encoder.encode(image, GRID), GRID);
        double error = 0;
        int n = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int a = image.getRGB(x, y), b = seen(decoded, encoder, x, y);
            error += Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.abs((a & 255) - (b & 255));
            n += 3;
        }
        assertTrue(error / n < 6, "mean channel error " + error / n);
    }

    @Test
    void truecolorRoundTripWithin555() {
        TrueColorEncoder encoder = new TrueColorEncoder();
        Random random = new Random(3);
        BufferedImage image = image(encoder, (x, y) -> random.nextInt(0x1000000));
        int[] decoded = ShaderReferenceDecoder.decode(encoder.encode(image, GRID), GRID);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int a = image.getRGB(x, y), b = seen(decoded, encoder, x, y);
            for (int shift : new int[] {16, 8, 0})
                assertTrue(Math.abs((a >> shift & 255) - (b >> shift & 255)) <= 4, "pixel " + x + "," + y);
        }
    }

    @Test
    void mapModeTilesCarryNoSignature() {
        MapModeEncoder encoder = new MapModeEncoder();
        BufferedImage image = image(encoder, (x, y) -> (x & 1) == 0 ? 0xFFFFFF : 0x191919);
        byte[] canvas = encoder.encode(image, GRID);
        assertEquals(TileFormats.Mode.MAP, TileFormats.modeOf(canvas, GRID, 0, 0));
        assertEquals(TileFormats.Mode.PALETTE, TileFormats.modeOf(new PaletteEncoder().encode(image(new PaletteEncoder(), (x, y) -> 0x123456), GRID), GRID, 1, 1));
        assertEquals(TileFormats.Mode.TRUECOLOR, TileFormats.modeOf(new TrueColorEncoder().encode(image(new TrueColorEncoder(), (x, y) -> 0x123456), GRID), GRID, 1, 0));
    }

    @Test
    void wrongWindowSizeIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PaletteEncoder().encode(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), GRID));
        assertThrows(IllegalArgumentException.class, () -> new TrueColorEncoder().encode(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), GRID));
    }
}
