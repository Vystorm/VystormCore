package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.screen.MapColors;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Situation map pixels (0.76.0): marker placement, edge arrows, the facing arrow, distance digits, terrain shading, diffs. */
class PanelMapRasterTest {
    static final int W = 128, H = 127;
    static final byte RED = MapColors.table().nearest(MapMarker.RED);

    static PanelMapSpec spec(double scale, Float facing, boolean distances, PanelMapSpec.Marker... markers) {
        return new PanelMapSpec("world", 0, 0, scale, false, facing, distances, 1, 1, List.of(markers));
    }

    static byte px(byte[] canvas, int x, int y) { return canvas[y * W + x]; }

    static int count(byte[] canvas, byte colour, int x0, int y0, int x1, int y1) {
        int n = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) if (px(canvas, x, y) == colour) n++;
        return n;
    }

    static PanelMapSpec.Marker red(double x, double z) { return new PanelMapSpec.Marker(x, z, MapMarker.Shape.SQUARE, MapMarker.RED); }

    @Test
    void givenCentreAndScale_whenWorldPointsArePlaced_thenNorthIsUpAndScaleDividesTheOffset() {
        double[] p = PanelMapRaster.pixel(spec(2, null, false), W, H, 20, -10);
        assertEquals(64 + 10, p[0], 1e-9, "20 blocks east at 2 blocks per pixel = 10 px right");
        assertEquals(63.5 - 5, p[1], 1e-9, "10 blocks north = 5 px up");
        int[] back = PanelMapRaster.world(spec(2, null, false), W, H, 74, 58);
        assertEquals(21, back[0]);
        assertEquals(-10, back[1]);
    }

    @Test
    void givenMarkerInside_whenRendered_thenItsShapeSitsOnItsPixelWithADarkOutline() {
        byte[] c = PanelMapRaster.render(spec(1, null, false, red(10, -20)), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(RED, px(c, 74, 43));
        assertEquals(25, count(c, RED, 70, 39, 78, 47), "5 x 5 square");
        assertEquals(PanelMapRaster.OUTLINE, px(c, 74 + 3, 43), "outline right of the square");
        assertEquals(0, count(c, RED, 0, 0, 60, 126), "nothing elsewhere");
    }

    @Test
    void givenMarkerFarEast_whenPlaced_thenClampedToTheRightEdgeAsAnArrowPointingEast() {
        PanelMapRaster.Placed p = PanelMapRaster.place(PanelMapRaster.pixel(spec(1, null, false), W, H, 1000, 0), W, H);
        assertTrue(p.edge());
        assertEquals(W - 1 - PanelMapRaster.INSET, p.x(), 1e-9);
        assertEquals(63.5, p.y(), 1e-9);
        assertEquals(1, p.dx(), 1e-9);
        byte[] c = PanelMapRaster.render(spec(1, null, false, red(1000, 0)), W, H, PanelMapRaster.NO_TERRAIN);
        assertTrue(count(c, RED, 115, 58, 127, 69) >= 8, "arrow at the east edge");
        assertEquals(0, count(c, RED, 0, 0, 110, 126), "not inside the map");
        // the arrow is wider at its back (west) than at its tip (east)
        assertTrue(count(c, RED, 120, 58, 120, 69) > count(c, RED, 125, 58, 125, 69));
    }

    @Test
    void givenMarkerFarNorthWest_whenPlaced_thenOnTheRayFromTheCentreInsideTheInset() {
        PanelMapRaster.Placed p = PanelMapRaster.place(PanelMapRaster.pixel(spec(1, null, false), W, H, -500, -500), W, H);
        assertTrue(p.edge());
        assertEquals(PanelMapRaster.INSET, Math.min(p.x(), p.y()), 1e-9, "stops at the first inset edge it meets");
        assertEquals(p.x() - 64, p.y() - 63.5, 1e-6, "on the diagonal");
        assertEquals(-Math.sqrt(0.5), p.dx(), 1e-9);
    }

    @Test
    void givenYaw_whenFacingArrowDrawn_thenItsTipPointsThatWay() {
        byte white = PanelMapRaster.ARROW;
        byte[] north = PanelMapRaster.render(spec(1, 180f, false), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(white, px(north, 64, 63 - 3), "yaw 180 = north = up");
        assertNotEquals(white, px(north, 64, 63 + 3));
        byte[] east = PanelMapRaster.render(spec(1, -90f, false), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(white, px(east, 64 + 3, 63), "yaw -90 = east = right");
        assertNotEquals(white, px(east, 64 - 3, 63));
        byte[] south = PanelMapRaster.render(spec(1, 0f, false), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(white, px(south, 64, 63 + 3), "yaw 0 = south = down");
        byte[] none = PanelMapRaster.render(spec(1, null, false), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(0, count(none, white, 0, 0, W - 1, H - 1), "no facing, no arrow");
    }

    @Test
    void givenDistances_whenOn_thenDigitsBesideTheMarkerAndNoneWhenOff() {
        byte[] on = PanelMapRaster.render(spec(1, null, true, red(30, 0)), W, H, PanelMapRaster.NO_TERRAIN);
        assertTrue(count(on, PanelMapRaster.LABEL, 99, 55, 120, 70) >= 8, "'30m' right of the marker");
        byte[] off = PanelMapRaster.render(spec(1, null, false, red(30, 0)), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(0, count(off, PanelMapRaster.LABEL, 0, 0, W - 1, H - 1));
        assertEquals("30m", PanelMapRaster.distanceTag(30));
        assertEquals("1.5k", PanelMapRaster.distanceTag(1490));
        assertEquals("12k", PanelMapRaster.distanceTag(12_300));
    }

    @Test
    void givenDistanceTagAtTheRightEdge_whenDrawn_thenItMovesLeftOfTheMarkerAndStaysInside() {
        byte[] c = PanelMapRaster.render(spec(1, null, true, red(58, 0)), W, H, PanelMapRaster.NO_TERRAIN);
        assertTrue(count(c, PanelMapRaster.LABEL, 100, 55, 117, 70) >= 8, "left of a marker at x 122");
    }

    @Test
    void givenTerrainOff_whenRendered_thenDarkWithTheChunkGrid() {
        byte[] c = PanelMapRaster.render(spec(1, null, false), W, H, PanelMapRaster.NO_TERRAIN);
        // world x = px - 64 (+0.5 floor): x 0 is a chunk line at px 64
        assertEquals(PanelMapRaster.GRID, px(c, 64, 10));
        assertEquals(PanelMapRaster.BACKGROUND, px(c, 70, 10));
    }

    @Test
    void givenTerrain_whenRendered_thenBaseColourShadedLikeVanillaAndUnknownDark() {
        int grass = (MapColors.table().nearest(0x7FB238) & 0xFF) >> 2;
        // flat at 64, a step up to 70 at z >= 10, unknown west of x -20
        PanelMapRaster.Terrain t = (x, z) -> x < -20 ? PanelMapTerrain.UNKNOWN : PanelMapTerrain.pack(z >= 10 ? 70 : 64, grass);
        PanelMapSpec terrain = new PanelMapSpec("world", 0, 0, 1, true, null, false, 1, 1, List.of());
        byte[] c = PanelMapRaster.render(terrain, W, H, t);
        assertEquals((byte) (grass * 4 + 1), px(c, 70, 40), "flat: normal shade");
        assertEquals((byte) (grass * 4 + 2), px(c, 70, 73), "z 10 is higher than z 9 to its north: bright");
        assertEquals((byte) (grass * 4 + 1), px(c, 70, 80), "flat again on top");
        assertEquals(PanelMapRaster.DARK, px(c, 10, 40), "unknown/unloaded is dark");
    }

    @Test
    void givenTwoCanvases_whenCompared_thenOnlyChangedPixelsCount() {
        byte[] a = PanelMapRaster.render(spec(1, 180f, true, red(10, 10)), W, H, PanelMapRaster.NO_TERRAIN);
        byte[] b = PanelMapRaster.render(spec(1, 180f, true, red(10, 10)), W, H, PanelMapRaster.NO_TERRAIN);
        assertEquals(0, PanelMapRedraw.changedPixels(a, b), "same input, same pixels: nothing is sent");
        b[5] = (byte) 4;
        assertEquals(1, PanelMapRedraw.changedPixels(a, b));
        assertEquals(a.length, PanelMapRedraw.changedPixels(null, b), "nothing sent yet: all");
    }

    @Test
    void givenRefreshedPage_whenOnlyTheMapLinesChanged_thenTheLayoutStaysAndOtherChangesReplaceIt() {
        MapMarker.Shape dot = MapMarker.Shape.DOT;
        var near = Vystorm.vystorm_core.panel.MapView.around("world", 0, 0).marker(MapMarker.of(10, 0, dot, MapMarker.RED, "Boss")).build();
        var far = Vystorm.vystorm_core.panel.MapView.around("world", 0, 0).marker(MapMarker.of(90, 0, dot, MapMarker.RED, "Boss")).build();
        var a = PanelBlocksTest.layout(PanelMapBlockTest.page(near)).layout();
        var b = PanelBlocksTest.layout(PanelMapBlockTest.page(far)).layout();
        assertNotEquals(a.widgets(), b.widgets(), "the fallback lines differ (10 m / 90 m)");
        assertTrue(PanelMapRedraw.sameExceptMapTexts(a, b), "only the map's lines changed: send pixels only");
        var other = PanelBlocksTest.layout(Vystorm.vystorm_core.panel.Panel.page("Overview").size(Vystorm.vystorm_core.panel.Panel.Size.LARGE)
                .children(Vystorm.vystorm_core.panel.Ui.heading("Changed"), Vystorm.vystorm_core.panel.Ui.map("lage", far).tiles(2, 2))).layout();
        assertFalse(PanelMapRedraw.sameExceptMapTexts(a, other), "a changed heading needs the new layout");
    }

    @Test
    void givenBackgroundColours_whenMatched_thenTheyAreDistinctMapColours() {
        assertNotEquals(PanelMapRaster.GRID, PanelMapRaster.BACKGROUND);
        assertNotEquals(PanelMapRaster.DARK, PanelMapRaster.OUTLINE);
        assertNotEquals(PanelMapRaster.ARROW, PanelMapRaster.LABEL);
        assertNotEquals(RED, PanelMapRaster.LABEL);
    }

    @Test
    void givenDirections_whenOffsetsTurnAround_thenEightCompassPoints() {
        assertEquals(PanelMapLines.Dir.N, PanelMapLines.direction(0, -10));
        assertEquals(PanelMapLines.Dir.NE, PanelMapLines.direction(10, -10));
        assertEquals(PanelMapLines.Dir.E, PanelMapLines.direction(10, 1));
        assertEquals(PanelMapLines.Dir.S, PanelMapLines.direction(0, 10));
        assertEquals(PanelMapLines.Dir.SW, PanelMapLines.direction(-10, 10));
        assertEquals(PanelMapLines.Dir.W, PanelMapLines.direction(-10, 0));
        assertEquals(PanelMapLines.Dir.NW, PanelMapLines.direction(-10, -9));
    }
}
