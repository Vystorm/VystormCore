package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static Vystorm.vystorm_core.screen.internal.ScreenLayoutDiff.Change.*;

class ScreenLayoutDiffTest {
    @Test void givenKeyedWidget_whenPropertiesChange_thenChooseTheRequiredUpdate() {
        var old = ScreenWidget.button("go", 0, 0, .2, .1, "Go");
        var renamed = old.withText("Next");
        assertEquals(KEEP, ScreenLayoutDiff.change(old, old.withText("Go"), false));
        assertEquals(TEXT, ScreenLayoutDiff.change(old, renamed, false));
        assertEquals(REDRAW, ScreenLayoutDiff.change(old, old.withFill(0xff001122), false));
        assertEquals(REDRAW, ScreenLayoutDiff.change(old, old, true));
        assertEquals(ADD, ScreenLayoutDiff.change(null, old, false));
        assertEquals(ADD, ScreenLayoutDiff.change(old, ScreenWidget.label("go", 0, 0, .2, .1, "Go"), false));
        assertFalse(ScreenLayoutDiff.geometryChanged(List.of(old), List.of(renamed)));
        assertTrue(ScreenLayoutDiff.geometryChanged(List.of(old), List.of()));
    }
}
