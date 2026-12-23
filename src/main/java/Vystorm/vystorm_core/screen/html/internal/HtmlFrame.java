package Vystorm.vystorm_core.screen.html.internal;

import java.awt.image.BufferedImage;
import java.util.List;

/** The result of one HTML render: the whole page as an image (width = render width) and its interactive elements. */
public record HtmlFrame(BufferedImage page, List<HtmlHit> hits, long renderNanos) {
    public HtmlFrame { hits = List.copyOf(hits); }
}
