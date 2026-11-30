package Vystorm.vystorm_core.panel;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Wurzel eines Panels ({@code page}). Nicht threadsicher; pro Render neu bauen. @since 0.25.0 */
public final class Panel {
    public enum Size { SMALL, MEDIUM, LARGE, FULL }

    public enum Theme { VYSTORM, VANILLA }

    final Object title;
    Object subtitle;
    Ui.Icon icon;
    Size size = Size.MEDIUM;
    Theme theme;
    String accent;
    final List<Ui.Element<?>> children = new ArrayList<>();
    final List<Ui.Button> footer = new ArrayList<>();
    Object footerNote;
    Object footerStatus;
    String footerStatusColor;
    Ui.Nav back;

    private Panel(Object title) { this.title = Objects.requireNonNull(title); }

    /** @param title String, {@code Lang.ref} oder Adventure-{@code Component} */
    public static Panel page(Object title) { return new Panel(title); }

    public Panel subtitle(Object subtitle) { this.subtitle = subtitle; return this; }
    public Panel icon(Ui.Icon icon) { this.icon = icon; return this; }
    public Panel size(Size size) { this.size = Objects.requireNonNull(size); return this; }
    public Panel theme(Theme theme) { this.theme = theme; return this; }
    /** Plugin-Markenfarbe ({@code #RRGGBB}); das einzige überschreibbare Theme-Feld. */
    public Panel accent(String color) { this.accent = color; return this; }
    public Panel children(Ui.Element<?>... elements) { for (Ui.Element<?> e : elements) children.add(Objects.requireNonNull(e)); return this; }
    public Panel child(Ui.Element<?> element) { children.add(Objects.requireNonNull(element)); return this; }
    /** Feste Knopfleiste unten. */
    public Panel footer(Ui.Button... buttons) { for (Ui.Button b : buttons) footer.add(Objects.requireNonNull(b)); return this; }
    /**
     * Screen layout (capability {@code screen-layout}): one line on the left of the fixed bottom bar, beside the footer
     * buttons (for example the last change). Vystorm Screens draw it in the bar; dialog, chest, client mod and web page
     * ignore it, so it must not carry anything the player needs to act. String, {@code Lang.ref} or Component. @since 0.74.0
     */
    public Panel footerNote(Object text) { this.footerNote = text; return this; }
    /**
     * Panel block (capability {@code panel-form-rows}): a coloured status segment right after the bottom bar's note
     * ("ok, 18:02 by Admin1" in green). {@code color}: a theme name ({@code ok}, {@code warn}, {@code danger},
     * {@code accent}, {@code muted}) or {@code #RRGGBB}. Shown only on Vystorm Screens, like the note. @since 0.74.0
     */
    public Panel footerStatus(Object text, String color) { this.footerStatus = text; this.footerStatusColor = color; return this; }
    /**
     * Panel block (capability {@code panel-back}): a Back button to a parent page that the plugin names itself (name in
     * the own namespace or full id {@code ns:name}, {@code arg} as for {@link Ui.Button#navigate}). Vystorm Screens draw
     * Back in the header in place of Close (a screen opened as a child of another still goes back to that one), the
     * automatic dialog adds a Back button; a plugin's own chest fallback is not touched. @since 0.74.0
     */
    public Panel back(String panel, String arg) {
        this.back = new Ui.Nav(Objects.requireNonNull(panel, "panel"), arg == null ? "" : arg);
        return this;
    }
}
