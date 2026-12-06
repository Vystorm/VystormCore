package Vystorm.vystorm_core.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;

/**
 * One text row of a HUD dock tile (since 0.82.0): pieces from the left edge ({@link #left}) and pieces aligned to the
 * right edge ({@link #right}). Texts use the default Minecraft font; a row that is too wide is cut with "..". Immutable:
 * every method returns a new line.
 *
 * <pre>{@code
 * DockLine.text("Mining", DockColor.TEXT).icon(Material.IRON_PICKAXE).right("Lv 42", DockColor.MUTED);
 * DockLine.progress(0.63, DockColor.GREEN, "340 / 540 XP");
 * }</pre>
 */
public record DockLine(List<Piece> left, List<Piece> right) {
    /** A part of a line. */
    public sealed interface Piece permits Text, Icon, Bar {}

    /** Plain text in a dock colour. */
    public record Text(String text, DockColor colour) implements Piece {
        public Text {
            text = text == null ? "" : text;
            colour = colour == null ? DockColor.TEXT : colour;
        }
    }

    /**
     * An 8 px icon: a Bukkit {@code Material} (item sprite), an {@code EntityType} (its spawn egg as a stand-in figure)
     * or a {@code Player}/{@code OfflinePlayer} (the player's head). Anything else draws nothing.
     */
    public record Icon(Object icon) implements Piece {}

    /** A progress bar {@code width} GUI pixels wide (4 px high), {@code progress} 0..1. */
    public record Bar(double progress, DockColor colour, int width) implements Piece {
        public Bar {
            progress = Double.isNaN(progress) ? 0 : Math.max(0, Math.min(1, progress));
            colour = colour == null ? DockColor.GOLD : colour;
            width = Math.max(1, Math.min(127, width));
        }
    }

    public DockLine {
        left = List.copyOf(Objects.requireNonNull(left, "left"));
        right = List.copyOf(Objects.requireNonNull(right, "right"));
    }

    /** A line without pieces (an empty row inside a tile). */
    public static DockLine empty() { return new DockLine(List.of(), List.of()); }

    /** A line that starts with {@code text}. */
    public static DockLine text(String text, DockColor colour) { return empty().then(text, colour); }

    /** A bar over most of the row with an optional label after it. */
    public static DockLine progress(double progress, DockColor colour, String label) {
        DockLine line = empty().bar(progress, colour, label == null || label.isEmpty() ? 140 : 84);
        return label == null || label.isEmpty() ? line : line.then(" " + label, DockColor.MUTED);
    }

    /**
     * The text of an Adventure component with its colours (each colour mapped to the nearest {@link DockColor});
     * formatting other than colour is dropped. Only text children are read.
     */
    public static DockLine of(Component component) {
        List<Piece> out = new ArrayList<>();
        flatten(component, null, out);
        return new DockLine(out, List.of());
    }

    private static void flatten(Component component, TextColor inherited, List<Piece> out) {
        if (component == null) return;
        TextColor colour = component.color() == null ? inherited : component.color();
        if (component instanceof TextComponent text && !text.content().isEmpty())
            out.add(new Text(text.content(), DockColor.of(colour, DockColor.TEXT)));
        for (Component child : component.children()) flatten(child, colour, out);
    }

    /** Adds text after the left pieces. */
    public DockLine then(String text, DockColor colour) { return withLeft(new Text(text, colour)); }

    /** Adds an icon after the left pieces. */
    public DockLine icon(Object icon) { return withLeft(new Icon(icon)); }

    /** Adds a bar after the left pieces. */
    public DockLine bar(double progress, DockColor colour, int width) { return withLeft(new Bar(progress, colour, width)); }

    /** Adds text to the right-aligned pieces (drawn in the order added, ending at the right edge). */
    public DockLine right(String text, DockColor colour) {
        List<Piece> next = new ArrayList<>(right);
        next.add(new Text(text, colour));
        return new DockLine(left, next);
    }

    private DockLine withLeft(Piece piece) {
        List<Piece> next = new ArrayList<>(left);
        next.add(piece);
        return new DockLine(next, right);
    }
}
