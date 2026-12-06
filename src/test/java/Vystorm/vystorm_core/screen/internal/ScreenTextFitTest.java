package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

class ScreenTextFitTest {
    private static ScreenWidget label(String id, double u, double width, String text) {
        return ScreenWidget.label(id, u, 0.5, width, 0.04, Component.text(text)).withTextHeight(0.034);
    }

    private static double preferred() { return Math.max(.05, 0.034 / ScreenRuntime.LINE * .8); }

    @Test
    void textNeverShrinksBelowTheMinimumShare() {
        ScreenWidget w = label("a", 0, 0.05, "A very long label that cannot fit");
        double scale = ScreenRuntime.fittedScale(w, 0.001, 0, false, false);
        assertEquals(preferred() * ScreenRuntime.MIN_TEXT_SHARE, scale, 1e-12);
        double step = preferred() / 3;
        double snapped = ScreenRuntime.fittedScale(w, 0.001, step, false, false);
        assertTrue(snapped >= ScreenRuntime.minimumScale(preferred(), step));
        assertTrue(snapped > step * 1.5, "one pixel text is unreadable: " + snapped);
    }

    @Test
    void smallWindowTextKeepsTwoPixelSteps() {
        double step = preferred() / 1.7;   // the intended size is only about 1.7 pixel steps
        ScreenWidget w = label("a", 0, 0.05, "A very long label that cannot fit");
        assertTrue(ScreenRuntime.fittedScale(w, 0.001, step, false, false) >= 2 * step, "never down to one unreadable pixel step");
    }

    @Test
    void textThatFitsKeepsItsSize() {
        ScreenWidget w = label("a", 0, 1, "Polls");
        assertEquals(preferred(), ScreenRuntime.fittedScale(w, 50, 0, false, false), 1e-12);
    }

    @Test
    void fixedHubTextIsNotRaisedOrCut() {
        ScreenWidget tab = ScreenWidget.button("tab", 0, 0.5, 0.05, 0.04, Component.text("Long tab")).withTextHeight(0.034);
        double step = 0.01;
        assertEquals(ScreenRuntime.fittedScale(tab, 1, step, true, false), ScreenRuntime.fittedScale(tab, 0.001, step, true, false));
    }

    @Test
    void centredLabelsInOneRowShareTheSmallestScale() {
        ScreenWidget polls = label("polls", 0, 0.3, "Polls");
        ScreenWidget first = label("first", 0.3, 0.1, "First steps");
        ScreenWidget other = ScreenWidget.label("below", 0, 0.9, 0.3, 0.04, Component.text("Polls")).withTextHeight(0.034);
        List<ScreenWidget> all = List.of(polls, first, other);
        double a = ScreenRuntime.rowScale(polls, all, false, 0, false, false);
        double b = ScreenRuntime.rowScale(first, all, false, 0, false, false);
        assertEquals(a, b, 1e-12);
        assertTrue(a < preferred(), "the narrow neighbour pulls the row down");
        assertTrue(a >= preferred() * ScreenRuntime.MIN_TEXT_SHARE - 1e-12);
        assertEquals(preferred(), ScreenRuntime.rowScale(other, all, false, 0, false, false), 1e-12, "another row is untouched");
    }

    @Test
    void rowStopsAtTheMinimumAndTheLongestIsEllipsized() {
        ScreenWidget polls = label("polls", 0, 0.3, "Polls");
        ScreenWidget first = label("first", 0.3, 0.05, "First steps and more");
        List<ScreenWidget> all = List.of(polls, first);
        double floor = preferred() * ScreenRuntime.MIN_TEXT_SHARE;
        assertEquals(floor, ScreenRuntime.rowScale(polls, all, false, 0, false, false), 1e-12);
        assertEquals(floor, ScreenRuntime.rowScale(first, all, false, 0, false, false), 1e-12);
        // at the floor the long label still does not fit, so the runtime ellipsizes it
        assertTrue(floor > ScreenRuntime.fitLimit(first, all, 0, false, false));
    }

    private static ScreenWidget value(String id, double u, double width, String text) {
        return label(id, u, width, text).withAlign(ScreenWidget.Align.END);
    }

    @Test
    void widthsUseTheRealGlyphAdvances() {
        assertEquals(2 + 3, ScreenRuntime.textWidth("l"), "l is three pixels wide");
        assertEquals(2 + 4, ScreenRuntime.textWidth("["), "brackets are four");
        assertEquals(2 + 5 + 5, ScreenRuntime.textWidth("fk"));
        assertEquals(2 + 9, ScreenRuntime.textWidth("▣"), "symbol glyphs use the 9 px fallback advance");
    }

    @Test
    void shortRightAlignedValuesAreNeverEllipsizedAndNeverLimitTheirScale() {
        ScreenWidget off = value("v", 0.9, 0.01, "OFF");
        assertTrue(ScreenRuntime.shortValue(off));
        assertEquals(Double.POSITIVE_INFINITY, ScreenRuntime.fitLimit(off, List.of(off), 0, false, false));
        assertEquals(preferred(), ScreenRuntime.fittedScale(off, Double.POSITIVE_INFINITY, 0, false, false), 1e-12);
        assertTrue(ScreenRuntime.shortValue(value("c", 0.9, 0.01, "423 of 423")));
        assertFalse(ScreenRuntime.shortValue(value("l", 0.9, 0.01, "A rather long right aligned text")));
        assertFalse(ScreenRuntime.shortValue(label("s", 0.9, 0.01, "OFF")), "only right-aligned labels count as values");
    }

    @Test
    void theLeftLabelOfARowYieldsRoomToTheValue() {
        ScreenWidget name = ScreenWidget.label("name", 0, 0.5, 1.0, 0.04, Component.text("Lock this painting"))
                .withTextHeight(0.034).withAlign(ScreenWidget.Align.START);
        ScreenWidget off = value("v", 0.95, 0.05, "OFF");
        double alone = ScreenRuntime.availableWidth(name, List.of(name), 0, false, false);
        double withValue = ScreenRuntime.availableWidth(name, List.of(name, off), 0, false, false);
        assertEquals(1.0 - 2 * 0.02, alone, 1e-9);
        assertTrue(withValue < alone, "the value needs more than its own 0.05 box, so the name gives way");
        ScreenWidget other = ScreenWidget.label("other", 0, 0.9, 1.0, 0.04, Component.text("x")).withAlign(ScreenWidget.Align.START);
        assertEquals(1.0 - 2 * 0.02, ScreenRuntime.availableWidth(other, List.of(other, off), 0, false, false), 1e-9, "another row is untouched");
    }

    @Test
    void aCaptionInATallTileWrapsAtASpaceInsteadOfBeingCut() {
        ScreenWidget tile = ScreenWidget.button("t", 0, 0, 0.19, 0.16, Component.text("First steps")).withTextHeight(0.04);
        assertTrue(ScreenRuntime.canWrap(tile));
        assertArrayEquals(new String[] {"First", "steps"}, ScreenRuntime.splitInTwo("First steps"));
        double one = ScreenRuntime.textWidth("First steps"), two = Math.max(ScreenRuntime.textWidth("First"), ScreenRuntime.textWidth("steps"));
        assertTrue(two < one);
        double wrapped = ScreenRuntime.fitLimit(tile, List.of(tile), 0, false, false);
        ScreenWidget flat = ScreenWidget.button("t", 0, 0, 0.19, 0.04, Component.text("First steps")).withTextHeight(0.04);
        assertFalse(ScreenRuntime.canWrap(flat), "a box without room for a second line is ellipsized instead");
        assertTrue(wrapped > ScreenRuntime.fitLimit(flat, List.of(flat), 0, false, false));
        assertNull(ScreenRuntime.splitInTwo("Herbarium"));
        assertNull(ScreenRuntime.splitInTwo("a" + (char) 10 + "b"));
    }

    @Test
    void tileLabelsOfOneRowShareOneScale() {
        ScreenWidget a = ScreenWidget.button("a", 0, 0, 0.19, 0.16, Component.text("Polls")).withTextHeight(0.04);
        ScreenWidget b = ScreenWidget.button("b", 0.2, 0, 0.19, 0.16, Component.text("First steps")).withTextHeight(0.04);
        ScreenWidget c = ScreenWidget.button("c", 0.4, 0, 0.19, 0.16, Component.text("Herbarium of trees")).withTextHeight(0.04);
        List<ScreenWidget> all = List.of(a, b, c);
        double sa = ScreenRuntime.rowScale(a, all, false, 0, false, false);
        assertEquals(sa, ScreenRuntime.rowScale(b, all, false, 0, false, false), 1e-12);
        assertEquals(sa, ScreenRuntime.rowScale(c, all, false, 0, false, false), 1e-12);
        assertTrue(sa >= 0.04 / ScreenRuntime.LINE * .8 * ScreenRuntime.MIN_TEXT_SHARE - 1e-12);
    }
}
