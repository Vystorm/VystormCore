package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.ScreenSpec;
import org.junit.jupiter.api.Test;

class ScreenBackgroundTest {
    @Test void givenConfigTexts_whenParsed_thenSeeThroughOnlyWhenAskedAndDarkOtherwise() {
        assertEquals(ScreenBackground.Style.SEE_THROUGH, ScreenBackground.Style.parse("see-through"));
        assertEquals(ScreenBackground.Style.SEE_THROUGH, ScreenBackground.Style.parse(" See_Through "));
        assertEquals(ScreenBackground.Style.SEE_THROUGH, ScreenBackground.Style.parse("transparent"));
        assertEquals(ScreenBackground.Style.DARK, ScreenBackground.Style.parse("dark"));
        assertEquals(ScreenBackground.Style.DARK, ScreenBackground.Style.parse("black-room"));
        assertEquals(ScreenBackground.Style.DARK, ScreenBackground.Style.parse(null), "servers without the key get the dark room");
        assertEquals(ScreenBackground.Style.DARK, ScreenBackground.Style.parse("nonsense"));
        for (var style : ScreenBackground.Style.values()) assertEquals(style, ScreenBackground.Style.parse(style.key()));
    }

    @Test void givenStandardBackdrop_whenLooked_thenPlayerChoiceDecides() {
        var dark = ScreenBackground.of(ScreenSpec.Backdrop.BLACK, ScreenBackground.Style.DARK, 1);
        assertTrue(dark.room());
        assertTrue(dark.opaque());
        var light = ScreenBackground.of(ScreenSpec.Backdrop.BLACK, ScreenBackground.Style.SEE_THROUGH, 0);
        assertFalse(light.room());
        assertEquals(ScreenBackground.LEVELS[0], light.opacity());
        assertEquals(ScreenBackground.LEVELS[2], ScreenBackground.of(ScreenSpec.Backdrop.BLACK, ScreenBackground.Style.SEE_THROUGH, 9).opacity());
        assertTrue(ScreenBackground.LEVELS[0] < ScreenBackground.LEVELS[1] && ScreenBackground.LEVELS[1] < ScreenBackground.LEVELS[2]);
    }

    @Test void givenOtherBackdrops_whenLooked_thenKeptAsTheScreenAsks() {
        for (var asked : new ScreenSpec.Backdrop[] { ScreenSpec.Backdrop.DIM, ScreenSpec.Backdrop.GRAY, ScreenSpec.Backdrop.WHITE, ScreenSpec.Backdrop.NONE }) {
            var look = ScreenBackground.of(asked, ScreenBackground.Style.DARK, 1);
            assertFalse(look.room());
            assertEquals(asked.opacity(), look.opacity());
            assertEquals(asked.rgb(), look.rgb());
        }
    }
}
