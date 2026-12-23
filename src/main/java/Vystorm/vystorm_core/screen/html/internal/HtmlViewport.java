package Vystorm.vystorm_core.screen.html.internal;

import java.util.List;
import java.util.Optional;

/** Which part of a rendered page the canvas shows: a window of fixed height that scrolls in steps over the page. */
public final class HtmlViewport {
    /** Pixels per scroll step (one wheel notch). */
    public static final int STEP = 48;
    /** Width of the scroll strip at the right edge of long pages (image pixels). */
    public static final int STRIP = 24;

    private int pageHeight;
    private final int windowHeight;
    private int top;

    public HtmlViewport(int pageHeight, int windowHeight) {
        this.pageHeight = pageHeight;
        this.windowHeight = windowHeight;
    }

    public int top() { return top; }

    public int windowHeight() { return windowHeight; }

    /** A new frame of the same page: keeps the position as far as the new height allows. */
    public void pageHeight(int height) { pageHeight = height; top = Math.min(top, maxTop()); }

    /** Scrolls by {@code steps} (positive = down), clamped; true when the window moved. */
    public boolean scrollBy(int steps) {
        int next = Math.max(0, Math.min(maxTop(), top + steps * STEP));
        boolean moved = next != top;
        top = next;
        return moved;
    }

    /** The element under the window pixel {@code (x, y)}. */
    public Optional<HtmlHit> hitAt(List<HtmlHit> hits, int x, int y) {
        for (HtmlHit hit : hits) if (hit.contains(x, y + top)) return Optional.of(hit);
        return Optional.empty();
    }

    public boolean needsScrollButtons() { return pageHeight > windowHeight; }

    private int maxTop() { return Math.max(0, pageHeight - windowHeight); }
}
