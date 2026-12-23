package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.MapColors;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.html.internal.MapModeEncoder;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MapModeEncoderTest {
    private static final MapColors COLOURS = MapColors.table();
    private final MapModeEncoder encoder = new MapModeEncoder();

    @Test
    void describesItself() {
        assertEquals("map", encoder.id());
        assertEquals(127, encoder.visibleRowsPerTile());
        assertEquals(128, encoder.pixelsPerTileWidth());
    }

    @Test
    void flatColoursMapToNearestExactly() {
        var grid = new ScreenWidget.MapGrid(2, 1);
        int rgb = COLOURS.rgb(COLOURS.pickerOrder()[17]);
        byte[] out = encoder.encode(fill(grid.pixelWidth(), grid.pixelHeight(), rgb), grid);
        byte expected = COLOURS.nearest(rgb);
        for (byte b : out) assertEquals(expected, b);
    }

    @Test
    void gradientIsDithered() {
        var grid = new ScreenWidget.MapGrid(2, 1);
        int w = grid.pixelWidth(), h = grid.pixelHeight();
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int g = x * 255 / (w - 1); image.setRGB(x, y, g << 16 | g << 8 | g); }
        byte[] out = encoder.encode(image, grid);
        Set<Byte> row = new HashSet<>();
        for (int x = 0; x < w; x++) row.add(out[60 * w + x]);
        assertTrue(row.size() >= 3, "distinct colours in a row: " + row.size());
        for (int x = 8; x < w - 8; x += 16) {
            double in = 0, got = 0;
            for (int y = 0; y < h; y++) for (int dx = -8; dx < 8; dx++) {
                in += image.getRGB(x + dx, y) & 0xFF;
                got += COLOURS.rgb(out[y * w + x + dx]) & 0xFF;
            }
            in /= h * 16; got /= h * 16;
            assertEquals(in, got, 255 * 0.06, "column " + x);
        }
    }

    @Test
    void outputSizeMatchesGrid() {
        var grid = new ScreenWidget.MapGrid(3, 2);
        assertEquals(grid.pixelWidth() * grid.pixelHeight(),
                encoder.encode(fill(grid.pixelWidth(), grid.pixelHeight(), 0x336699), grid).length);
        assertThrows(IllegalArgumentException.class, () -> encoder.encode(fill(10, 10, 0), grid));
    }

    static BufferedImage fill(int w, int h, int rgb) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) image.setRGB(x, y, rgb);
        return image;
    }
}
