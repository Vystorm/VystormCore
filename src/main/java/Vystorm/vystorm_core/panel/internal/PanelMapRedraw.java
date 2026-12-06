package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.List;
import java.util.Objects;

/**
 * Redraw rules of situation maps on panel screens (0.76.0). When the frames are shown, {@link #sameExceptMapTexts} tells when
 * the map pixels alone can be sent. {@link #changedPixels} keeps an identical canvas from being sent at all (a changed
 * one goes through {@code ScreenSession.setMap}, which sends only the changed rectangles). Pure. Core-internal.
 */
final class PanelMapRedraw {
    private PanelMapRedraw() {}

    /** Number of differing pixels; all of {@code next} when nothing was sent yet or the size changed. */
    static int changedPixels(byte[] previous, byte[] next) {
        if (previous == null || previous.length != next.length) return next.length;
        int n = 0;
        for (int i = 0; i < next.length; i++) if (previous[i] != next[i]) n++;
        return n;
    }

    /**
     * True when both layouts have the same size and widgets, except for the placeholder text of map widgets (their
     * fallback lines carry live distances). Then the screen keeps its layout and only map pixels are sent.
     */
    static boolean sameExceptMapTexts(ScreenLayout a, ScreenLayout b) {
        if (a == null || b == null) return false;
        if (a.width() != b.width() || a.height() != b.height()) return false;
        List<ScreenWidget> x = a.widgets(), y = b.widgets();
        if (x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) {
            ScreenWidget p = x.get(i), q = y.get(i);
            if (p.kind() == ScreenWidget.Kind.MAP && q.kind() == ScreenWidget.Kind.MAP) {
                if (!p.withText("").equals(q.withText(""))) return false;
            } else if (!Objects.equals(p, q)) {
                return false;
            }
        }
        return true;
    }
}
