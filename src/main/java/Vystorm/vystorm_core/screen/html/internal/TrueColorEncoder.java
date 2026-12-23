package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;

import java.awt.image.BufferedImage;

/**
 * Colour mode {@code truecolor}: two neighbouring map pixels carry one image pixel in RGB555
 * ({@code v = i1 * 244 + i2}, i = sorted-RGB index). 64 image pixels across and 126 rows per tile (row 0 = signature).
 */
public final class TrueColorEncoder implements TileEncoder {
    @Override public String id() { return "truecolor"; }
    @Override public int visibleRowsPerTile() { return ScreenWidget.MapGrid.TILE_HEIGHT - 1; }
    @Override public int pixelsPerTileWidth() { return ScreenWidget.MapGrid.TILE_WIDTH / 2; }

    @Override
    public byte[] encode(BufferedImage window, ScreenWidget.MapGrid grid) {
        TileFormats.checkSize(window, this, grid);
        int width = grid.pixelWidth();
        byte[] canvas = new byte[width * grid.pixelHeight()];
        java.util.Arrays.fill(canvas, TileFormats.sortedByte(0));
        for (int ty = 0; ty < grid.rows(); ty++) {
            for (int tx = 0; tx < grid.columns(); tx++) {
                int x0 = tx * ScreenWidget.MapGrid.TILE_WIDTH, y0 = ty * ScreenWidget.MapGrid.TILE_HEIGHT;
                TileFormats.writeSignature(canvas, width, x0, y0, TileFormats.SIG_TRUECOLOR);
                for (int row = 1; row < ScreenWidget.MapGrid.TILE_HEIGHT; row++) {
                    int wy = ty * visibleRowsPerTile() + row - 1;
                    for (int ix = 0; ix < pixelsPerTileWidth(); ix++) {
                        int v = TileFormats.to555(window.getRGB(tx * pixelsPerTileWidth() + ix, wy));
                        int at = (y0 + row) * width + x0 + ix * 2;
                        canvas[at] = TileFormats.sortedByte(v / TileFormats.TABLE_SIZE);
                        canvas[at + 1] = TileFormats.sortedByte(v % TileFormats.TABLE_SIZE);
                    }
                }
            }
        }
        return canvas;
    }
}
