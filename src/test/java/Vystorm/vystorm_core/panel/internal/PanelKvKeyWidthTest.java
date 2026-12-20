package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 0.89.0: the key column of a key/value block keeps its widest key whole and has a floor (Worlds "Generat…" at 480 px). */
class PanelKvKeyWidthTest {

    @Test
    void givenShortKeys_whenSized_thenTheColumnNeverFallsBelowTheFloor() {
        double floor = ScreenRuntime.naturalTextWidth(PanelScreenLayout.KV_KEY_MIN_TEXT, 0.03, 0.0083);
        double type = ScreenRuntime.naturalTextWidth("Type", 0.03, 0.0083);
        double w = PanelScreenLayout.kvKeyWidth(List.of(type, type), floor, 0.01);
        assertEquals(ScreenRuntime.startLabelBox(floor) + 0.01, w, 1e-12);
    }

    @Test
    void givenALongKey_whenSized_thenItGetsItsWholeTextPlusBothPaddingsAndTheGap() {
        double floor = ScreenRuntime.naturalTextWidth(PanelScreenLayout.KV_KEY_MIN_TEXT, 0.03, 0.0083);
        double gen = ScreenRuntime.naturalTextWidth("Generator", 0.03, 0.0083);
        double longer = ScreenRuntime.naturalTextWidth("Inventory group", 0.03, 0.0083);
        double w = PanelScreenLayout.kvKeyWidth(List.of(gen, longer), floor, 0.01);
        assertEquals(ScreenRuntime.startLabelBox(Math.max(longer, floor)) + 0.01, w, 1e-12);
        assertTrue(w - 0.01 > longer, "padding comes on top of the text");
    }
}
