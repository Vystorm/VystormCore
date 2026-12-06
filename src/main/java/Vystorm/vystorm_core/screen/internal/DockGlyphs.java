package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.DockColor;
import Vystorm.vystorm_core.screen.DockLine;
import Vystorm.vystorm_core.screen.DockSide;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/**
 * Glyph building for the HUD dock (since 0.82.0). The whole dock of a player is ONE boss bar title. Every row of every
 * tile is written from the title's origin and the pen is moved back afterwards, so the title's net width is 0 and the
 * client puts its origin at the screen centre. The Core shader ({@code text.vsh}) moves text whose colour has
 * red = {@link #RIGHT_MARKER} (right dock) or {@link #LEFT_MARKER} (left dock and target view) to that side: x = the
 * distance from the origin, y = green (pixels from the side's top) plus the glyph's offset inside its boss bar row,
 * colour = palette entry blue. Glyph geometry stays within the row band the shader expects (-4..14 px around the row's
 * text origin). Pure, tested without a server.
 */
public final class DockGlyphs {
    public static final String FONT = "vystorm_screens:dock";
    public static final int RIGHT_MARKER = 2, LEFT_MARKER = 3;
    /** Width of a tile, padding inside, height of a text row, slot pitch (two rows plus a 2 px gap). */
    public static final int WIDTH = 160, PAD = 5, LINE = 10, SLOT = 22, STRIP = 2;
    /**
     * Background slice (8 x 10, ascent 8: covers the row from 1 px above the text), gap strip (8 x 10 with only the top
     * 2 rows drawn), bar pieces 1, 2, 4 ... 64 px wide (7 high, rows 2..5 drawn). A glyph's ascent may not exceed its
     * height, so thin glyphs carry transparent rows.
     */
    static final char BG = '', STRIP_GLYPH = '', BAR0 = '';
    static final int BAR_PIECES = 7;

    private DockGlyphs() {}

    public static String fontJson() {
        StringBuilder spaces = new StringBuilder();
        for (int i = 0; i < 9; i++) spaces.append(i == 0 ? "" : ",").append("\"").append(unicode(HudGlyphs.SPACE_NEG + i)).append("\":").append(-(1 << i));
        for (int i = 0; i < 8; i++) spaces.append(",\"").append(unicode(HudGlyphs.SPACE_POS + i)).append("\":").append(1 << i);
        StringBuilder out = new StringBuilder("{\"providers\":[");
        out.append("{\"type\":\"bitmap\",\"file\":\"vystorm_screens:dock_bg.png\",\"ascent\":8,\"height\":").append(LINE).append(",\"chars\":[\"").append(unicode(BG)).append("\"]},");
        out.append("{\"type\":\"bitmap\",\"file\":\"vystorm_screens:dock_strip.png\",\"ascent\":8,\"height\":").append(LINE).append(",\"chars\":[\"").append(unicode(STRIP_GLYPH)).append("\"]},");
        for (int i = 0; i < BAR_PIECES; i++)
            out.append("{\"type\":\"bitmap\",\"file\":\"vystorm_screens:dock_bar").append(1 << i).append(".png\",\"ascent\":7,\"height\":7,\"chars\":[\"").append(unicode(BAR0 + i)).append("\"]},");
        out.append("{\"type\":\"space\",\"advances\":{").append(spaces).append("}}]}");
        return out.toString();
    }

    private static String unicode(int c) { return String.format("\\u%04X", c); }

    /** A run of the title: dock-font glyphs, default-font text or an icon component, all in one palette colour. */
    record Run(Object content, int palette, int advance) {}

    record Glyphs(String text) {}

    /**
     * A block of rows on one side: {@code top} = pixel offset of the first row from the side's top, {@code rows} rows of
     * {@link #LINE} px with a background, then {@code strips} gap strips of {@link #STRIP} px (so a tile spanning n slots
     * fills its slots seamlessly).
     */
    public record Block(DockSide side, int top, int rows, int strips, List<DockLine> lines, boolean highlight) {}

    /** Rows of a tile spanning {@code slots} slots. */
    public static int rows(int slots) { return slots * 2; }

    /** Gap strips of a tile spanning {@code slots} slots. */
    public static int strips(int slots) { return (slots - 1) * (SLOT - 2 * LINE) / STRIP; }

    /**
     * A block for a tile spanning {@code slots} slots: trailing rows without a line are not drawn (a 2-slot tile with
     * three lines is three rows high, no empty background row); a tile that fills all its rows keeps the gap strips.
     */
    public static Block blockFor(DockSide side, int top, int slots, List<DockLine> lines, boolean highlight) {
        int full = rows(slots);
        int rows = Math.max(1, Math.min(full, lines.size()));
        return new Block(side, top, rows, rows == full ? strips(slots) : 0, lines, highlight);
    }

    /** The boss bar title for all blocks. {@code icons} turns an icon object into a sprite component (or null). */
    public static Component title(List<Block> blocks, Function<Object, Component> icons) {
        Component out = Component.empty();
        for (Block block : blocks) {
            int marker = block.side() == DockSide.LEFT ? LEFT_MARKER : RIGHT_MARKER;
            int panel = block.highlight() ? HudGlyphs.PANEL_GLOW : HudGlyphs.PANEL;
            for (int r = 0; r < block.rows(); r++) {
                int y = block.top() + r * LINE;
                List<Run> runs = new ArrayList<>();
                runs.add(background(BG, panel));
                if (r < block.lines().size()) runs.addAll(row(block.lines().get(r), icons));
                runs.add(rewind(runs));
                out = out.append(component(runs, marker, y));
            }
            for (int s = 0; s < block.strips(); s++) {
                int y = block.top() + block.rows() * LINE + s * STRIP;
                out = out.append(component(List.of(background(STRIP_GLYPH, panel)), marker, y));
            }
        }
        return out;
    }

    /** Slices across the tile width; net advance 0. */
    static Run background(char slice, int palette) {
        StringBuilder glyphs = new StringBuilder();
        int slices = WIDTH / 8;
        for (int i = 0; i < slices; i++) glyphs.append(slice).append(HudGlyphs.space(-1));   // a bitmap glyph advances width + 1
        glyphs.append(HudGlyphs.space(-slices * 8));
        return new Run(new Glyphs(glyphs.toString()), palette, 0);
    }

    static Run gap(int px) { return new Run(new Glyphs(HudGlyphs.space(px)), HudGlyphs.TEXT, px); }

    private static Run rewind(List<Run> runs) {
        int pen = 0;
        for (Run run : runs) pen += run.advance();
        return gap(-pen);
    }

    /** The runs of one text row: padding, left pieces (cut to fit), right pieces ending at the right padding. */
    static List<Run> row(DockLine line, Function<Object, Component> icons) {
        List<Run> right = new ArrayList<>();
        for (DockLine.Piece piece : line.right()) right.addAll(piece(piece, icons, WIDTH - 2 * PAD));
        int rightWidth = advance(right);
        if (rightWidth > WIDTH - 2 * PAD) { right = fit(right, WIDTH - 2 * PAD); rightWidth = advance(right); }
        int budget = WIDTH - 2 * PAD - (rightWidth > 0 ? rightWidth + 4 : 0);
        List<Run> left = new ArrayList<>();
        for (DockLine.Piece piece : line.left()) left.addAll(piece(piece, icons, budget));
        left = fit(left, budget);
        List<Run> out = new ArrayList<>();
        out.add(gap(PAD));
        out.addAll(left);
        if (!right.isEmpty()) {
            out.add(gap(WIDTH - PAD - rightWidth - PAD - advance(left)));
            out.addAll(right);
        }
        return out;
    }

    private static List<Run> piece(DockLine.Piece piece, Function<Object, Component> icons, int max) {
        return switch (piece) {
            case DockLine.Text text -> text.text().isEmpty() ? List.of() : List.of(new Run(text.text(), text.colour().palette(), HudGlyphs.width(text.text())));
            case DockLine.Icon icon -> {
                Component sprite = icon.icon() == null ? null : icons.apply(icon.icon());
                yield sprite == null ? List.of() : List.of(new Run(sprite, HudGlyphs.TEXT, HudGlyphs.ICON_ADVANCE), gap(2));
            }
            case DockLine.Bar bar -> bar(bar.progress(), bar.colour().palette(), Math.min(bar.width(), max));
        };
    }

    /** A bar of {@code width} px: the filled part in {@code palette}, the rest in the empty colour. */
    static List<Run> bar(double progress, int palette, int width) {
        List<Run> out = new ArrayList<>();
        if (width <= 0) return out;
        int filled = (int) Math.round(Math.max(0, Math.min(1, progress)) * width);
        if (filled > 0) out.add(new Run(new Glyphs(barGlyphs(filled)), palette, filled));
        if (filled < width) out.add(new Run(new Glyphs(barGlyphs(width - filled)), HudGlyphs.EMPTY, width - filled));
        return out;
    }

    /** Bar pieces for {@code px} pixels, each followed by one pixel back (a bitmap glyph advances its width + 1). */
    static String barGlyphs(int px) {
        StringBuilder out = new StringBuilder();
        String back = HudGlyphs.space(-1);
        for (int bit = BAR_PIECES - 1; bit >= 0; bit--) {
            while (px >= (1 << bit)) { out.append((char) (BAR0 + bit)).append(back); px -= 1 << bit; }
        }
        return out.toString();
    }

    /** Keeps runs within {@code max} px; a text run that crosses the edge is cut with "..", later runs are dropped. */
    static List<Run> fit(List<Run> runs, int max) {
        List<Run> out = new ArrayList<>();
        int used = 0;
        for (Run run : runs) {
            if (used + run.advance() <= max) { out.add(run); used += run.advance(); continue; }
            if (run.content() instanceof String text) {
                String cut = cut(text, max - used);
                if (!cut.isEmpty()) out.add(new Run(cut, run.palette(), HudGlyphs.width(cut)));
            }
            break;
        }
        return out;
    }

    /** The longest start of {@code text} that fits {@code px} with ".." appended (code points kept whole). */
    static String cut(String text, int px) {
        int dots = HudGlyphs.width("..");
        if (px < dots) return "";
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            int w = HudGlyphs.width(ch);
            if (used + w + dots > px) break;
            out.append(ch);
            used += w;
            i += Character.charCount(cp);
        }
        return out.toString().stripTrailing() + "..";
    }

    static int advance(List<Run> runs) {
        int w = 0;
        for (Run run : runs) w += run.advance();
        return w;
    }

    /** Every run coloured (marker, y, palette). */
    static Component component(List<Run> runs, int marker, int y) {
        int green = Math.max(0, Math.min(255, y));
        Component out = Component.empty();
        for (Run run : runs) {
            TextColor colour = TextColor.color(marker, green, run.palette());
            Component piece = switch (run.content()) {
                case Glyphs glyphs -> glyphs.text().isEmpty() ? null : Component.text(glyphs.text()).font(Key.key(FONT)).color(colour);
                case String text -> Component.text(text).color(colour);
                case Component sprite -> sprite.color(colour);
                default -> null;
            };
            if (piece != null) out = out.append(piece);
        }
        return out;
    }

    /** Dock colour of a HUD card accent. */
    static DockColor accent(Vystorm.vystorm_core.screen.HudCard.Accent accent) {
        return switch (accent) { case GREEN -> DockColor.GREEN; case RED -> DockColor.RED; case PURPLE -> DockColor.PURPLE; default -> DockColor.GOLD; };
    }

    /** The rows of a HUD corner card (Huds.show) as dock lines: title and value, bar and bar text, footer. */
    public static List<DockLine> card(Vystorm.vystorm_core.screen.HudCard card) {
        List<DockLine> out = new ArrayList<>();
        DockLine top = card.icon() == null ? DockLine.empty() : DockLine.empty().icon(card.icon());
        top = top.then(card.title(), card.highlight() ? DockColor.GOLD : DockColor.TEXT);
        if (card.value() != null && !card.value().isEmpty()) top = top.right(card.value(), card.highlight() ? DockColor.GOLD : DockColor.MUTED);
        out.add(top);
        if (card.progress() >= 0) {
            out.add(DockLine.empty().bar(card.progress(), accent(card.accent()), card.barText() == null || card.barText().isEmpty() ? 140 : 64)
                    .then(card.barText() == null || card.barText().isEmpty() ? "" : " " + card.barText(), DockColor.MUTED));
        } else {
            out.add(DockLine.text(card.barText() == null ? "" : card.barText(), DockColor.MUTED));
        }
        if (card.footer() != null && !card.footer().isEmpty()) out.add(DockLine.text(card.footer(), card.highlight() ? DockColor.GOLD : DockColor.GREEN));
        return out;
    }

    /** The target view rows: head/figure and name, health bar and numbers, armour bar (when there is armour). */
    public static List<DockLine> target(Vystorm.vystorm_core.screen.DockTarget target, String armorLabel) {
        List<DockLine> out = new ArrayList<>();
        DockLine head = target.icon() == null ? DockLine.empty() : DockLine.empty().icon(target.icon());
        out.add(head.then(target.name(), target.nameColour()));
        double share = target.health() / target.maxHealth();
        out.add(DockLine.empty().bar(share, share > 0.5 ? DockColor.GREEN : share > 0.25 ? DockColor.GOLD : DockColor.RED, 96)
                .then(" " + number(target.health()) + " / " + number(target.maxHealth()), DockColor.MUTED));
        if (target.armor() > 0) out.add(DockLine.empty().bar(Math.min(1, target.armor() / 20.0), DockColor.GRAY, 96)
                .then(" " + armorLabel + " " + number(target.armor()), DockColor.MUTED));
        return out;
    }

    static String number(double value) {
        double rounded = Math.round(value * 10) / 10.0;
        return rounded == Math.rint(rounded) ? String.valueOf((long) rounded) : String.valueOf(rounded);
    }
}
