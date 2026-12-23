package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.html.internal.HtmlHit;
import Vystorm.vystorm_core.screen.html.internal.HtmlViewport;
import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HtmlViewportTest {
    @Test
    void scrollClampsAtTopAndBottom() {
        HtmlViewport view = new HtmlViewport(1000, 400);
        assertFalse(view.scrollBy(-1), "already at the top");
        assertEquals(0, view.top());
        assertTrue(view.scrollBy(2));
        assertEquals(2 * HtmlViewport.STEP, view.top());
        assertTrue(view.scrollBy(100));
        assertEquals(600, view.top(), "bottom = page height - window height");
        assertFalse(view.scrollBy(1));
    }

    @Test
    void hitMapFollowsScroll() {
        HtmlHit low = new HtmlHit("low", "", HtmlHit.Kind.BUTTON, "", new Rectangle(10, 500, 100, 40));
        HtmlViewport view = new HtmlViewport(1000, 400);
        assertTrue(view.hitAt(List.of(low), 20, 110).isEmpty(), "not visible yet");
        view.scrollBy(10);
        assertEquals("low", view.hitAt(List.of(low), 20, 510 - view.top()).orElseThrow().id());
    }

    @Test
    void scrollButtonsOnlyWhenTaller() {
        assertFalse(new HtmlViewport(400, 400).needsScrollButtons());
        assertFalse(new HtmlViewport(200, 400).needsScrollButtons());
        assertTrue(new HtmlViewport(401, 400).needsScrollButtons());
    }

    @Test
    void shorterPageNeverScrolls() {
        HtmlViewport view = new HtmlViewport(200, 400);
        assertFalse(view.scrollBy(5));
        assertEquals(0, view.top());
    }
}
