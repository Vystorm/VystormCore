package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;

import java.awt.image.BufferedImage;

/**
 * Turns the visible part of a rendered HTML page into the map colour bytes of a MAP widget
 * ({@code ScreenSession.setMap}). Each colour mode is one encoder; the shader in Core's pack decodes the non-vanilla
 * ones. Pure function, any thread.
 */
public interface TileEncoder {
    /** Config value of this mode ({@code screens.html.colour-mode}). */
    String id();

    /** Image rows one map tile shows (127 = all; less when rows carry data for the shader). */
    int visibleRowsPerTile();

    /** Image pixels one map tile shows across (128 = all; 64 when two map pixels make one image pixel). */
    int pixelsPerTileWidth();

    /** Image size an encoder takes for {@code grid}: {@code {width, height}} in image pixels. */
    default int[] windowSize(ScreenWidget.MapGrid grid) {
        return new int[] { grid.columns() * pixelsPerTileWidth(), grid.rows() * visibleRowsPerTile() };
    }

    /**
     * The canvas bytes ({@code grid.pixelWidth() x grid.pixelHeight()}, row-major, y down) for {@code window}, which
     * must have exactly {@link #windowSize} pixels.
     *
     * @throws IllegalArgumentException when the window has another size
     */
    byte[] encode(BufferedImage window, ScreenWidget.MapGrid grid);
}
