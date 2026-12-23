package Vystorm.vystorm_core.screen.html.internal;

import java.awt.Rectangle;

/**
 * One interactive element of a rendered HTML screen and where it is on the full page image (pixels, y down).
 *
 * @param id    the element's {@code id}, or a generated {@code el-<n>} in document order
 * @param name  the {@code name} attribute, or empty
 * @param kind  what the element is
 * @param value {@code href} for links, the {@code value} attribute for buttons and fields, the selected option for selects
 * @param box     the element's border box on the page image
 * @param checked for CHECKBOX and RADIO: whether it is ticked
 * @param options for SELECT: the option values in order
 */
public record HtmlHit(String id, String name, Kind kind, String value, Rectangle box, boolean checked, java.util.List<String> options) {
    public enum Kind { LINK, BUTTON, SUBMIT, INPUT, TEXTAREA, SELECT, CHECKBOX, RADIO }

    public HtmlHit(String id, String name, Kind kind, String value, Rectangle box) { this(id, name, kind, value, box, false, java.util.List.of()); }

    public HtmlHit(String id, String name, Kind kind, String value, Rectangle box, boolean checked) { this(id, name, kind, value, box, checked, java.util.List.of()); }

    public HtmlHit {
        name = name == null ? "" : name;
        value = value == null ? "" : value;
        box = new Rectangle(box);
        options = options == null ? java.util.List.of() : java.util.List.copyOf(options);
    }

    @Override public Rectangle box() { return new Rectangle(box); }

    /** Whether the page pixel {@code (x, y)} lies on this element. */
    public boolean contains(int x, int y) { return box.contains(x, y); }
}
