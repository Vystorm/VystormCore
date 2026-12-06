package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;

/** Compares the two possible pointer positions on one pinned screen. */
public final class ScreenPointerFlip {
    private static final double SIGMA = .03, DECAY = .9, LIMIT = 3, THRESHOLD = 8;
    private double score;
    private int clicks;
    private String lastSuccessfulHit;

    /** Widget ids alone cannot distinguish a near miss from a mirrored pointer. */
    @Deprecated
    public boolean click(String hit, String mirrored, long now) {
        return false;
    }

    boolean click(ScreenLayout layout, Iterable<ScreenWidget> widgets, double u, double v,
                  double mirrorU, double mirrorV, String hit) {
        clicks = Math.min(4, clicks + 1);
        if (hit != null) {
            boolean repeated = hit.equals(lastSuccessfulHit);
            lastSuccessfulHit = hit;
            if (repeated) {
                score = 0;
                return false;
            }
        }
        double real = Double.POSITIVE_INFINITY, mirror = Double.POSITIVE_INFINITY;
        double width = layout.width(), height = layout.height();
        double x = u + width / 2, y = height / 2 - v;
        double mirrorX = mirrorU + width / 2, mirrorY = height / 2 - mirrorV;
        for (ScreenWidget widget : widgets) {
            if (!widget.clickable()) continue;
            // Clip to the panel, as ScreenLayout.hit does. Measure each axis in fractions of its panel dimension.
            double left = Math.max(0, widget.u()), right = Math.min(width, widget.u() + widget.width());
            double top = Math.max(0, widget.v()), bottom = Math.min(height, widget.v() + widget.height());
            if (!(left <= right && top <= bottom)) continue;
            real = Math.min(real, distanceSquared(x, y, left, right, top, bottom, width, height));
            mirror = Math.min(mirror, distanceSquared(mirrorX, mirrorY, left, right, top, bottom, width, height));
        }
        double evidence = real == mirror ? 0 : Math.clamp((real - mirror) / (2 * SIGMA * SIGMA), -LIMIT, LIMIT);
        score = Math.max(0, score * DECAY + evidence);
        if (clicks >= 4 && score >= THRESHOLD) {
            reset();
            return true;
        }
        return false;
    }

    private static double distanceSquared(double x, double y, double left, double right,
                                          double top, double bottom, double width, double height) {
        double dx = (x - Math.clamp(x, left, right)) / width;
        double dy = (y - Math.clamp(y, top, bottom)) / height;
        return dx * dx + dy * dy;
    }

    public void reset() {
        score = 0;
        clicks = 0;
        lastSuccessfulHit = null;
    }
}
