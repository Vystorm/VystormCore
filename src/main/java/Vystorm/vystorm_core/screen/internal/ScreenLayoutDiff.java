package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.Collection;

/** Compares widgets in drawing order. The session owns the displays for each (id, kind) pair. */
final class ScreenLayoutDiff {
    enum Change { KEEP, ADD, TEXT, REDRAW }

    static Change change(ScreenWidget previous, ScreenWidget next, boolean derivedStyleChanged) {
        if (previous == null || previous.kind() != next.kind()) return Change.ADD;
        if (derivedStyleChanged) return Change.REDRAW;
        if (previous.equals(next)) return Change.KEEP;
        return previous.withText(next.text()).equals(next) ? Change.TEXT : Change.REDRAW;
    }

    static boolean geometryChanged(Collection<ScreenWidget> before, Collection<ScreenWidget> after) {
        if (before.size() != after.size()) return true;
        var oldOrder = before.iterator();
        for (ScreenWidget w : after) {
            ScreenWidget old = oldOrder.next();
            if (!old.id().equals(w.id()) || old.kind() != w.kind() || old.u() != w.u() || old.v() != w.v()
                    || old.height() != w.height() || old.width() != w.width() || hasBox(old) != hasBox(w)
                    || old.clickable() != w.clickable()) return true;
        }
        return false;
    }

    static boolean hasBox(ScreenWidget w) {
        return w.kind() == ScreenWidget.Kind.FILL || w.kind() == ScreenWidget.Kind.MAP || w.kind() == ScreenWidget.Kind.BUTTON
                || w.kind() == ScreenWidget.Kind.INPUT || (w.restingFill() >>> 24) > 0 || w.selected();
    }

    private ScreenLayoutDiff() {}
}
