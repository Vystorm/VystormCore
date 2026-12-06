package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.StorageTerminal.Entry;
import net.kyori.adventure.text.Component;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class TerminalLayout {
    static final int STOCK_ROWS = 5;
    enum Sort { AMOUNT, NAME }

    static List<Entry> select(List<Entry> all, String category, String query, Sort sort) {
        String needle = query.toLowerCase(Locale.ROOT);
        Comparator<Entry> order = sort == Sort.AMOUNT ? Comparator.comparingLong(Entry::amount).reversed()
                : Comparator.comparing(e -> InventoryScreenLayout.plain(e.name()), String.CASE_INSENSITIVE_ORDER);
        return all.stream().filter(e -> category.equals("ALL") || category.equals(e.category()))
                .filter(e -> InventoryScreenLayout.plain(e.name()).toLowerCase(Locale.ROOT).contains(needle))
                .sorted(order.thenComparing(Entry::key)).toList();
    }

    /**
     * Toolbar capacity text (2026-12-02): a provider value that is a plain number of 1000 or more is shortened like the
     * tile counts ("23040" -> "23k"), so label and value keep fitting at one pixel per font texel; anything else
     * (units, words, small numbers) stays exactly as the provider wrote it.
     */
    static String compactNumber(String text, Locale locale) {
        if (text == null) return "";
        try {
            BigDecimal value = new BigDecimal(text.trim());
            if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(1000)) < 0) return text;
            return amount(value.setScale(0, RoundingMode.HALF_UP).longValueExact(), locale);
        } catch (NumberFormatException | ArithmeticException notPlain) {
            return text;
        }
    }

    static String amount(long count, Locale locale) {
        BigDecimal value = BigDecimal.valueOf(count);
        int unit = 0;
        while (value.compareTo(BigDecimal.valueOf(1000)) >= 0) {
            value = value.movePointLeft(3);
            unit++;
        }
        value = value.setScale(unit > 0 && value.compareTo(BigDecimal.TEN) < 0 ? 1 : 0, RoundingMode.HALF_UP);
        if (value.intValue() == 1000) {
            value = BigDecimal.ONE;
            unit++;
        }
        return NumberFormat.getNumberInstance(locale).format(value) + List.of("", "k", "M", "G", "T", "P", "E").get(unit);
    }

    static int row(int size, int columns, int rows, long requested) {
        return (int) Math.clamp(requested, 0, Math.max(0, (size + (long) columns - 1) / columns - rows));
    }

    static double fraction(long used, long max) {
        return max <= 0 ? 0 : Math.clamp((double) used / max, 0, 1);
    }

    /** Snap a font texel to framebuffer pixels, keeping long labels inside their box. */
    static double textScale(double preferred, double limit, double pixelStep) {
        double ratio = preferred / pixelStep;
        double whole = Math.floor(ratio);
        double steps = Math.max(1, ratio >= whole + 0.3 ? whole + 1 : whole);
        double fitting = Math.floor(limit / pixelStep);
        return Math.min(steps, Math.max(1, fitting)) * pixelStep * 1.02;
    }

    static final int HOVER_TEXT = 0x11141A;
    static final List<String> OVERLAY_SUFFIXES = List.of("-count", "-label", "-name");

    static Component hoverText(Component text) {
        return text.color(net.kyori.adventure.text.format.TextColor.color(HOVER_TEXT))
                .children(text.children().stream().map(TerminalLayout::hoverText).toList());
    }

    record Rect(double x, double y, double w, double h) {
        Rect part(double col, double row, double width, double height) {
            return new Rect(x + col*w, y + row*h, width*w, height*h);
        }
    }
    /** Mockup coordinates, scaled together so gutters, type and hit boxes stay in proportion. */
    record Frame(double width, double height, double unit, boolean expanded, boolean sidebar) {
        Rect box(double x, double y, double w, double h) { return new Rect((x + (sidebar ? 216 : 0))*unit,y*unit,w*unit,h*unit); }
        double right() { return expanded ? 1094 : 782; }
        Rect title() { return box(18,14,right()-204,30); }
        Rect chest() { return box(right()-174,14,80,30); }
        Rect close() { return box(right()-82,14,82,30); }
        Rect category() { return box(18,54,132,34); }
        Rect search() { return box(158,54,278,34); }
        Rect sort() { return box(444,54,140,34); }
        Rect capacityLabel() { return box(592,54,72,21); }
        Rect capacityValue() { return box(664,54,118,21); }
        Rect capacityBar() { return box(592,79,190,8); }
        Rect stock() { return box(18,98,500,276); }
        Rect stockCell(int i) { return box(18+i%9*56,98+i/9*56,52,52); }
        Rect scrollArrow(boolean down) { return box(528,down ? 322 : 98,52,52); }
        Rect scrollbar() { return box(541,150,26,172); }
        Rect side(int i) { return box(590,98+i*43,192,39); }
        Rect pager(boolean next) { return box(next ? 688 : 590,357,94,17); }
        Rect divider() { return box(18,382,764,18); }
        Rect playerCell(int i) { return box(18+i%9*48,406+i/9*48+(i>=27 ? 5 : 0),44,44); }
        Rect footer() { return box(18,608,right()-18,20); }
        Rect craft() { return expanded ? box(796,54,298,545) : null; }
        Rect recipeSearch() { return box(796,258,298,34); }
        Rect recipeRow(int i) { return box(796,300+i*60,298,56); }
        Rect gridTitle() { return box(796,54,162,28); }
        Rect resultTitle() { return box(1002,54,92,28); }
        Rect craftCell(int slot) { return box(796+slot%3*54,88+slot/3*54,50,50); }
        Rect arrow(int size) { return box(964,88+(size*54-4-30)/2.,32,30); }
        Rect result(int size) { return box(1022,88+(size*54-4-52)/2.,52,52); }
    }

    static Frame frame(ScreenProfile profile, boolean expanded) {
        return frame(profile, expanded, false);
    }

    static Frame frame(ScreenProfile profile, boolean expanded, boolean sidebar) {
        int width = (expanded ? 1112 : 800) + (sidebar ? 216 : 0);
        int height = 638;
        double unit = Math.min(.002 * profile.scale(),
                Math.min(profile.viewWidth()*.92/width, profile.viewHeight()*.86/height));
        return new Frame(width*unit,height*unit,unit,expanded,sidebar);
    }
}
