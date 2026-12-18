package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

/** 0.88.4 GUI matrix fixes: panels fit a narrow field of view, captions shrink instead of being cut, long values use the free row. */
class ScreenGuiFitTest {
    private static final double BORDER = ScreenRuntime.PANEL_BORDER;

    @Test
    void givenDisplayScreenAtFov30_whenFitted_thenItIsDrawnSmallerInsideTheView() {
        ScreenProfile fov30 = ScreenProfile.DEFAULT.withFov(30);
        double k = ScreenGeometry.viewFit(1.25 + BORDER, 1.0 + BORDER, fov30.viewWidth(), fov30.viewHeight());
        assertTrue(k < 1, "Display (1.25 x 1.0) is taller than the FOV 30 view " + fov30.viewHeight());
        assertTrue((1.0 + BORDER) * k <= fov30.viewHeight() * 0.96 + 1e-9);
        assertTrue((1.25 + BORDER) * k <= fov30.viewWidth() * 0.96 + 1e-9);
    }

    @Test
    void givenPanelThatFits_whenFitted_thenItKeepsItsSize() {
        ScreenProfile normal = ScreenProfile.DEFAULT;
        assertEquals(1.0, ScreenGeometry.viewFit(1.25 + BORDER, 1.0 + BORDER, normal.viewWidth(), normal.viewHeight()));
        assertEquals(1.0, ScreenGeometry.viewFit(0, 1, 1, 1), "nothing to fit");
        assertEquals(1.0, ScreenGeometry.viewFit(1, 1, Double.NaN, 1), "unknown view");
    }

    @Test
    void givenUltrawideAtFov30_whenAWidePanelIsFitted_thenTheHeightDecides() {
        ScreenProfile ultrawide = new ScreenProfile(2560.0 / 1080.0, 30, 1.0);
        double k = ScreenGeometry.viewFit(2.25 + BORDER, 1.2 + BORDER, ultrawide.viewWidth(), ultrawide.viewHeight());
        assertEquals(0.96 * ultrawide.viewHeight() / (1.2 + BORDER), k, 1e-12);
        assertTrue(ScreenGeometry.viewFit(50, 50, 1, 1) >= 0.2, "never smaller than a fifth");
    }

    @Test
    void givenFov110_whenAPanelFits_thenItGrowsToItsSizeAtFov70ButStaysInTheView() {
        ScreenProfile wide = ScreenProfile.DEFAULT.withFov(110);
        double grow = wide.viewHeight() / ScreenProfile.DEFAULT.viewHeight();
        assertTrue(grow > 2, "FOV 110 shows about twice as much: " + grow);
        assertEquals(grow, ScreenGeometry.viewFit(0.9 + BORDER, 0.55 + BORDER, wide.viewWidth(), wide.viewHeight(), grow), 1e-12, "the demo keeps its FOV 70 size");
        double big = ScreenGeometry.viewFit(2.25 + BORDER, 1.2 + BORDER, wide.viewWidth(), wide.viewHeight(), grow);
        assertTrue(big >= 1 && (1.2 + BORDER) * big <= 0.96 * wide.viewHeight() + 1e-9 && (2.25 + BORDER) * big <= 0.96 * wide.viewWidth() + 1e-9, "never larger than the view: " + big);
        assertEquals(1.0, ScreenGeometry.viewFit(1.25 + BORDER, 1.0 + BORDER, ScreenProfile.DEFAULT.viewWidth(), ScreenProfile.DEFAULT.viewHeight(), 1.0), "FOV 70: unchanged");
    }

    @Test
    void givenAnyFov_whenASmallPanelIsFitted_thenItTakesTheSameShareOfTheScreenAsAt70() {
        for (int fov : new int[] { 30, 50, 70, 90, 110 }) {
            ScreenProfile p = ScreenProfile.DEFAULT.withFov(fov);
            double grow = p.viewHeight() / ScreenProfile.DEFAULT.viewHeight();
            double k = ScreenGeometry.viewFit(0.9 + BORDER, 0.55 + BORDER, p.viewWidth(), p.viewHeight(), grow);
            assertEquals((0.55 + BORDER) / ScreenProfile.DEFAULT.viewHeight(), (0.55 + BORDER) * k / p.viewHeight(), 1e-12, "share at FOV " + fov);
        }
    }

    private static double preferred(double th) { return Math.max(.05, th / ScreenRuntime.LINE * .8); }

    @Test
    void givenTileCaptionAt720p_whenTwoPixelStepsAreTooWide_thenTheWholeWordIsShownSmaller() {
        // main menu tile: text height 0.04, 0.19 wide; 1280x720 at FOV 70 with the HUD hidden: one pixel step 0.0884
        double step = ScreenProfile.DEFAULT.screenViewHeight(true) / 720 / ScreenRuntime.PIXEL;
        ScreenWidget tile = ScreenWidget.button("t7", 0, 0.2, 0.19, 0.16, Component.text("Herbarium")).withTextHeight(0.04);
        double limit = ScreenRuntime.fitLimit(tile, List.of(tile), step, false, false);
        double scale = ScreenRuntime.fittedScale(tile, limit, step, false, false);
        assertTrue(ScreenRuntime.textWidth("Herbarium") * ScreenRuntime.PIXEL * scale <= 0.19 + 1e-9, "the whole word fits: " + scale);
        assertTrue(scale >= ScreenRuntime.shrinkFloor(preferred(0.04), step) - 1e-12, "not below 1.25 pixel steps");
    }

    @Test
    void givenTextThatCannotFitEvenSmall_whenFitted_thenTheTwoStepFloorAndTheEllipsisStay() {
        double step = preferred(0.034) / 1.7;
        ScreenWidget w = ScreenWidget.label("a", 0, 0.5, 0.05, 0.04, Component.text("A very long label that cannot fit")).withTextHeight(0.034);
        assertTrue(ScreenRuntime.fittedScale(w, 0.001, step, false, false) >= 2 * step);
    }

    @Test
    void givenLongRightAlignedValue_whenTheRowIsEmptyToTheLeft_thenItMayUseThatRoom() {
        ScreenWidget name = ScreenWidget.label("n", 0.05, 0.1, 1.2, 0.07, Component.text("VystormControl")).withAlign(ScreenWidget.Align.START);
        ScreenWidget value = ScreenWidget.label("v", 1.6, 0.1, 0.3, 0.07, Component.text("0 values changed")).withAlign(ScreenWidget.Align.END);
        double alone = value.width() - 2 * Math.min(0.02, value.width() * 0.05);
        double room = ScreenRuntime.availableWidth(value, List.of(name, value), 0, false, false);
        assertTrue(room > alone + 0.3, "the empty part of the row is used: " + room);
        double nameEnd = 0.05 + 0.02 + ScreenRuntime.textWidth("VystormControl") * ScreenRuntime.PIXEL * ScreenRuntime.fittedScale(name, Double.POSITIVE_INFINITY, 0, false, false);
        assertTrue(1.6 + 0.3 - Math.min(0.02, 0.3 * 0.05) - room >= nameEnd + ScreenRuntime.VALUE_GAP - 1e-9, "never over the name");
    }

    @Test
    void givenRightAlignedValueNextToAButton_whenFitted_thenTheButtonBoxIsKept() {
        ScreenWidget button = ScreenWidget.button("b", 1.0, 0.1, 0.5, 0.07, Component.text("Reset"));
        ScreenWidget value = ScreenWidget.label("v", 1.6, 0.1, 0.3, 0.07, Component.text("0 values changed")).withAlign(ScreenWidget.Align.END);
        double room = ScreenRuntime.availableWidth(value, List.of(button, value), 0, false, false);
        assertEquals(value.width() - 2 * Math.min(0.02, value.width() * 0.05) + (1.6 - (1.5 + ScreenRuntime.VALUE_GAP)), room, 1e-9);
    }
}
