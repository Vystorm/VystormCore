package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ScreenGeometryTest {
    @Test void givenSameDirection_whenPinned_thenPointerAtCentre() {
        double[] p = ScreenGeometry.pinnedPoint(30f, 10f, 30f, 10f, 1.0).orElseThrow();
        assertEquals(0, p[0], 1e-6); assertEquals(0, p[1], 1e-6);
    }
    @Test void givenLookRight_whenPinned_thenPointerMovesRight() {
        double[] p = ScreenGeometry.pinnedPoint(0f, 0f, 10f, 0f, 1.0).orElseThrow();
        assertTrue(p[0] > 0);
        assertEquals(Math.toRadians(10), p[0], 1e-6, "0.66.1: linear in the angle, not tan");
        assertEquals(0, p[1], 1e-6);
    }
    @Test void givenLookUp_whenPinned_thenPointerMovesUp() {
        double[] p = ScreenGeometry.pinnedPoint(0f, 0f, 0f, -10f, 1.0).orElseThrow();
        assertTrue(p[1] > 0);
    }
    @Test void givenLookRightAndUp_whenUnshaded_thenPointerMovesTheOtherWay() {
        double[] shader = ScreenGeometry.pinnedPoint(20f, 5f, 30f, -3f, 1.0).orElseThrow();
        double[] plain = ScreenGeometry.unshadedPoint(20f, 5f, 30f, -3f, 1.0).orElseThrow();
        assertTrue(shader[0] > 0 && shader[1] > 0);
        assertTrue(plain[0] < 0 && plain[1] < 0, "a world-fixed glyph moves against the head");
        assertEquals(-shader[0], plain[0] - ScreenGeometry.TIP_RIGHT, 0.02, "about the mirror image (perspective, tip)");
        assertEquals(-shader[1], plain[1] - ScreenGeometry.TIP_UP, 0.02);
    }
    @Test void givenAnchorView_whenUnshaded_thenTipNextToCentre() {
        double[] plain = ScreenGeometry.unshadedPoint(-40f, 12f, -40f, 12f, 1.0).orElseThrow();
        assertEquals(ScreenGeometry.TIP_RIGHT, plain[0], 1e-6);
        assertEquals(ScreenGeometry.TIP_UP, plain[1], 1e-6);
    }
    @Test void givenTurnedAway_whenUnshaded_thenEmpty() {
        assertTrue(ScreenGeometry.unshadedPoint(0f, 0f, 120f, 0f, 1.0).isEmpty());
    }
    @Test void givenLookBehind_whenPinned_thenEmpty() {
        assertTrue(ScreenGeometry.pinnedPoint(0f, 0f, 180f, 0f, 1.0).isEmpty());
    }
    @Test void givenStraightDown_whenPinned_thenNoNaN() {
        ScreenGeometry.pinnedPoint(0f, 0f, 0f, 90f, 1.0).ifPresent(p -> { assertFalse(Double.isNaN(p[0])); assertFalse(Double.isNaN(p[1])); });
        ScreenGeometry.pinnedPoint(0f, 90f, 0f, 90f, 1.0).ifPresent(p -> { assertFalse(Double.isNaN(p[0])); assertFalse(Double.isNaN(p[1])); });
    }
    @Test void givenLookRight_whenFloating_thenPointRightOnPlane() {
        double[] p = ScreenGeometry.floatingPoint(0f, 0f, 10f, 0f, 2.5).orElseThrow();
        assertEquals(2.5 * Math.tan(Math.toRadians(10)), p[0], 1e-6);
        assertEquals(0, p[1], 1e-6);
    }
    @Test void givenLookAway_whenFloating_thenEmpty() {
        assertTrue(ScreenGeometry.floatingPoint(0f, 0f, 120f, 0f, 2.5).isEmpty());
    }
    @Test void givenRotatedAnchor_whenSameView_thenBothModesAgreeAtCentre() {
        double[] a = ScreenGeometry.pinnedPoint(137f, -25f, 137f, -25f, 1.0).orElseThrow();
        double[] b = ScreenGeometry.floatingPoint(137f, -25f, 137f, -25f, 2.5).orElseThrow();
        assertEquals(0, a[0], 1e-6); assertEquals(0, b[1], 1e-6);
    }
}
