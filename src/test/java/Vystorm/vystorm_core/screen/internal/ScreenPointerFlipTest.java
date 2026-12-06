package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScreenPointerFlipTest {
    private final ScreenLayout layout = new ScreenLayout(1, 1, List.of(
            ScreenWidget.button("a", .1, .4, .1, .2, ""),
            ScreenWidget.button("b", .3, .4, .1, .2, "")));
    private final ScreenPointerFlip flip = new ScreenPointerFlip();

    private boolean click(double u, double mirrored) {
        return flip.click(layout, layout.widgets(), u, 0, mirrored, 0, layout.hit(u, 0).map(ScreenWidget::id).orElse(null));
    }

    @Test void strongEvidenceNeedsFourClicksOnFreshScreen() {
        for (int i = 0; i < 3; i++) assertFalse(click(.35, -.35));
        assertTrue(click(.35, -.35));
    }

    @Test void repeatedSuccessfulHitClearsInterveningEvidence() {
        assertFalse(click(-.35, -.35));
        assertFalse(click(.35, -.35));
        assertFalse(click(.35, -.35));
        assertFalse(click(-.35, -.35));
        assertFalse(click(.35, -.35));
        assertFalse(click(.35, -.35));
        assertTrue(click(.35, -.35));
    }

    @Test void layoutResetDiscardsPriorEvidence() {
        for (int i = 0; i < 3; i++) assertFalse(click(.35, -.35));
        flip.reset();
        assertFalse(click(.35, -.35));
    }

    @Test void equalDistancesSupplyNoEvidence() {
        for (int i = 0; i < 20; i++) {
            assertFalse(click(-.15, -.35));
            assertFalse(click(.35, .35));
        }
    }
}
