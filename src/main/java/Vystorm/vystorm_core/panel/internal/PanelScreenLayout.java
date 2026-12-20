package Vystorm.vystorm_core.panel.internal;

import static Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits.KIND_CHANGE;
import static Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits.KIND_CLICK;
import static Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits.KIND_PAGE;
import static Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits.KIND_SELECT;
import static Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits.KIND_SORT;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenListLayout;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelColor;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelIcon;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelNode;
import Vystorm.vystorm_core.web.internal.clientproto.ui.Icon;
import Vystorm.vystorm_core.web.internal.clientproto.ui.UiText;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

/**
 * Lays a panel document out as a Vystorm Screen (since 0.58.0): header with title and close button, the page body as
 * real sections, rows, grids, tabs, tables, lists, bars and inputs, and a footer whose hint line shows what the pointer
 * is on. Pure: no server access except {@link Material} lookups, so it is tested without Bukkit. The body scrolls as a
 * whole with the mouse wheel ({@link View#scroll}); the panel shrinks to its content up to the visible height.
 *
 * <p>Look (owner approval 2026-11-15, mockup {@code docs/screens-mockups/menus.html}): panel slate {@code #1B1F27},
 * raised rows {@code #252A33}, lines {@code #343B47}, Vystorm gold {@code #E3B04B}, square shapes only. Core-internal.
 */
final class PanelScreenLayout {
    static final int TEXT = 0xF2F2F2, MUTED = 0x9AA3B2, GOLD = 0xE3B04B, INK = 0x252A33, OK = 0x6FCF7F, WARN = 0xE8A33D, BAD = 0xE06C6C;
    static final int RAISE = 0xD0252A33, RAISE_SOFT = 0x70252A33, LINE = 0xFF343B47, ROW_LIT = 0xF03A4352, CARD = 0x40303A48;
    /** 0.89.0 (calmer look): header and footer separators, a step above the panel slate. */
    static final int FRAME_LINE = 0xFF2A303A;
    static final String HINT = "hint", CLOSE = "close";
    /** 0.76.0 (panel-map): GUI pixels of one map tile on a panel screen (a 2 x 2 map is about 40 % of a 16:9 view high). */
    static final int MAP_TILE_PX = 64;

    /** Player-side view state that survives re-renders: tabs, form edits, scroll, collapsed sections, chosen rows. */
    static final class View {
        final Map<String, String> tabs = new HashMap<>();
        final Map<String, JsonElement> form = new HashMap<>();
        final Set<String> collapsed = new HashSet<>();
        final Set<String> expanded = new HashSet<>();
        final Map<String, String> chosen = new HashMap<>();
        double scroll;
        /** 0.74.0: scroll offset of each scrolling box (screen-layout {@code scrollY}), by box id. */
        final Map<String, Double> regions = new HashMap<>();
        /** 0.74.0: the selected row last brought into view per scrolling box. */
        final Map<String, String> regionSelected = new HashMap<>();
    }

    /**
     * 0.74.0: screen-only look of one element ({@code look}, {@code size} fields the shared schema ignores); {@code raw}
     * is the written element for the other screen-only fields (panel blocks: {@code head}, {@code px}, {@code frame},
     * {@code chosen}, {@code caption}), null when none.
     */
    record Hint(String look, String size, JsonObject raw) {
        Hint(String look, String size) { this(look, size, null); }
        String field(String name) { return raw != null && raw.get(name) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null; }
        int number(String name) { return raw != null && raw.get(name) instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 0; }
        boolean flag(String name) { return raw != null && raw.get(name) instanceof JsonPrimitive p && p.isBoolean() && p.getAsBoolean(); }
        UiText text(String name) {
            if (raw == null || !raw.has(name)) return UiText.EMPTY;
            try { return Vystorm.vystorm_core.web.internal.clientproto.ui.UiSchema.text(raw.get(name), name, 64, 2048); }
            catch (RuntimeException unreadable) { return UiText.EMPTY; }
        }
    }

    /** 0.74.0: a player head (skin owner id and name) to draw instead of the plain head item. */
    record HeadRef(String id, String name) {}

    /**
     * 0.74.0: all screen-only hints of a written document, the bottom bar's note and status segment, the page's own
     * Back target and the head of the page icon.
     */
    record Hints(Map<String, Hint> byId, UiText footerNote, UiText footerStatus, String footerStatusColor, Act.Navigate back, HeadRef pageHead) {
        static final Hints NONE = new Hints(Map.of(), UiText.EMPTY);
        Hints(Map<String, Hint> byId, UiText footerNote) { this(byId, footerNote, UiText.EMPTY, null, null, null); }
    }

    /** Screen-only fields of an element besides {@code look}/{@code size} (panel blocks, 0.74.0). */
    private static final List<String> RAW_FIELDS = List.of("head", "px", "frame", "chosen", "caption", "translate", "map");

    /** Texts the layout needs from the language files. */
    interface Texts {
        Component close();
        Component page(int page, int pages);
        Component scrollHint();
        /** Value text of a switched-on toggle in the list layout (0.66.0). */
        default Component on() { return Component.text("ON").color(TextColor.color(OK)); }
        default Component off() { return Component.text("OFF").color(TextColor.color(BAD)); }
        /** Position of the visible list rows, e.g. "3 to 12 of 27" (0.66.0). */
        default Component rows(int from, int to, int total) { return Component.text(from + "–" + to + " / " + total); }
        /** Click help of a list row: {@code number} (left more, right less), {@code choice} (next/previous) or {@code type}. */
        default Component listHelp(String kind) { return Component.empty(); }
        /** 0.71.1: the icon a list entry draws ({@code material} is the entry's item, never null): a Material, or a head. */
        default Object listIcon(String entryKey, Material material) { return material; }
        /** 0.74.0: what a player head with this skin owner draws (a {@code ScreenHeads.Head} or the plain head item). */
        default Object head(String playerId, String name) { return Material.PLAYER_HEAD; }
        /** 0.74.0: the label of a panel's own Back button ({@code Panel.back}). */
        default Component back() { return Component.text("Back"); }
    }

    /** What a click on a widget does. */
    sealed interface Act {
        record Close() implements Act {}
        /** A panel action through the normal checks; {@code alt} (may be null) is the value for a right click. */
        record Action(String elementId, int kind, String value, String alt, DialogDowngrade.Confirm confirm) implements Act {}
        record Navigate(String panel, String arg) implements Act {}
        record Web(String module, String page) implements Act {}
        record Tab(String tabsId, String tabId, boolean lazy) implements Act {}
        /** A field inside a form changed: stored in the view until the form is sent. {@code alt}: right click. */
        record FormSet(String elementId, JsonElement value, JsonElement alt) implements Act {}
        record Submit(String formId, JsonObject values, DialogDowngrade.Confirm confirm) implements Act {}
        /**
         * Text input: opens a typing dialog; {@code formId} null = send as CHANGE (or SEARCH). {@code number} (0.66.0): the
         * typed text is sent as a number (list rows of number fields).
         */
        record Edit(String elementId, UiText label, String value, int maxLength, String formId, boolean search, boolean number) implements Act {
            Edit(String elementId, UiText label, String value, int maxLength, String formId, boolean search) {
                this(elementId, label, value, maxLength, formId, search, false);
            }
        }
        record Toggle(String sectionKey) implements Act {}
    }

    /**
     * @param regionOf  0.74.0: widget id to the scrolling box it sits in
     * @param regionMax 0.74.0: largest scroll offset of each scrolling box
     */
    record Result(ScreenLayout layout, Map<String, Act> acts, Map<String, Component> hints, Component hint, double maxScroll,
                  Map<String, String> regionOf, Map<String, Double> regionMax, Map<String, PanelMapSpec> maps) {
        Result(ScreenLayout layout, Map<String, Act> acts, Map<String, Component> hints, Component hint, double maxScroll) {
            this(layout, acts, hints, hint, maxScroll, Map.of(), Map.of(), Map.of());
        }
        Result(ScreenLayout layout, Map<String, Act> acts, Map<String, Component> hints, Component hint, double maxScroll,
               Map<String, String> regionOf, Map<String, Double> regionMax) {
            this(layout, acts, hints, hint, maxScroll, regionOf, regionMax, Map.of());
        }
    }

    /** Sizes in panel units for scale {@code s}. */
    record Metrics(double width, double maxHeight, double s, double pixelStep) {
        double margin() { return 0.04 * s; }
        double head() { return 0.1 * s; }
        double foot() { return 0.065 * s; }
        double text() { return 0.042 * s; }
        double small() { return 0.034 * s; }
        double row() { return 0.066 * s; }
        double button() { return 0.062 * s; }
        double gap() { return 0.012 * s; }
        /** One GUI pixel of the panel protocol. */
        double px() { return 0.0042 * s; }
    }

    /** Panel size for a page: width from {@link PanelNode.Page.PageSize}, at most 92 % of the view. */
    static Metrics metrics(PanelNode.Page page, double viewWidth, double viewHeight, double scale) {
        return metrics(page, viewWidth, viewHeight, scale, 0);
    }

    static Metrics metrics(PanelNode.Page page, double viewWidth, double viewHeight, double scale, double pixelStep) {
        double s = scale;
        double wanted = switch (page.size() == null ? PanelNode.Page.PageSize.MEDIUM : page.size()) {
            case SMALL -> 1.05 * s;
            case MEDIUM -> 1.55 * s;
            case LARGE -> 2.25 * s;
            case FULL -> viewWidth * 0.9;
        };
        double width = Math.max(0.8, Math.min(viewWidth * 0.92, wanted));
        return new Metrics(width, Math.max(0.6, viewHeight * 0.86), s, pixelStep);
    }

    private final PanelDocument doc;
    private final View view;
    private final Metrics m;
    private final Texts texts;
    private final Set<String> lists;
    /** Content position {y, height} of every list entry row, for the "3 to 12 of 27" hint. */
    private final List<double[]> listRows = new ArrayList<>();
    private final List<ScreenWidget> body = new ArrayList<>();
    private final Map<String, Act> acts = new LinkedHashMap<>();
    private final Map<String, Component> hints = new HashMap<>();
    /** Display keys within a document node are independent of how many displays its siblings draw. */
    private static final class WidgetKeys {
        final String path;
        int part, child;
        WidgetKeys(String path) {
            // A dot separates list row parts for clipping. Panel element IDs can contain dots, but never '|'.
            this.path = path.replace('.', '|');
        }
    }

    private WidgetKeys keys = new WidgetKeys("page");
    private int sections, regionsSeen;
    private final Hints look;
    private final Map<String, String> regionOf = new HashMap<>();
    private final Map<String, Double> regionMax = new LinkedHashMap<>();
    /** 0.76.0: every placed map widget and what it shows. */
    private final Map<String, PanelMapSpec> maps = new HashMap<>();

    private PanelScreenLayout(PanelDocument doc, View view, Metrics m, Texts texts, Set<String> lists, Hints look) {
        this.look = look == null ? Hints.NONE : look;
        this.lists = lists == null ? Set.of() : lists;
        this.doc = doc;
        this.view = view;
        this.m = m;
        this.texts = texts;
    }

    /** @param status handler messages of the last action ({@code ✔ …}/{@code ✖ …}), shown in the hint line */
    static Result layout(PanelDocument doc, View view, Metrics m, Texts texts, List<String> status) {
        return layout(doc, view, m, texts, status, Set.of());
    }

    /** @param lists ids of the sections drawn with the list layout ({@link #listIds}) */
    static Result layout(PanelDocument doc, View view, Metrics m, Texts texts, List<String> status, Set<String> lists) {
        return layout(doc, view, m, texts, status, lists, Hints.NONE);
    }

    /** 0.74.0: with the screen-only hints of the written document ({@link #hints}). */
    static Result layout(PanelDocument doc, View view, Metrics m, Texts texts, List<String> status, Set<String> lists, Hints look) {
        return new PanelScreenLayout(doc, view, m, texts, lists, look).build(status);
    }

    /**
     * 0.74.0 (capability {@code screen-layout}): the {@code look}/{@code size} fields by element id and the page's
     * {@code footerNote}, read from the written document like {@link #listIds} (the shared schema ignores them).
     */
    static Hints hints(JsonObject document) {
        if (document == null) return Hints.NONE;
        Map<String, Hint> out = new HashMap<>();
        collectHints(document, out);
        UiText note = UiText.EMPTY, status = UiText.EMPTY;
        String statusColor = null;
        Act.Navigate back = null;
        HeadRef pageHead = null;
        if (document.get("root") instanceof JsonObject root) {
            Hint page = new Hint(null, null, root);
            note = page.text("footerNote");
            status = page.text("footerStatus");
            statusColor = page.field("footerStatusColor");
            if (root.get("back") instanceof JsonObject nav && str(nav, "panel") != null)
                back = new Act.Navigate(str(nav, "panel"), str(nav, "arg") == null ? "" : str(nav, "arg"));
            if (root.get("icon") instanceof JsonObject icon && str(icon, "head") != null) pageHead = new HeadRef(str(icon, "head"), str(icon, "headName"));
        }
        if (out.isEmpty() && note.isEmpty() && status.isEmpty() && back == null && pageHead == null) return Hints.NONE;
        return new Hints(Map.copyOf(out), note, status, statusColor, back, pageHead);
    }

    private static void collectHints(JsonElement e, Map<String, Hint> out) {
        if (e instanceof JsonObject o) {
            String look = o.get("look") instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
            String size = o.get("size") instanceof JsonPrimitive p && p.isString() && "text".equals(str(o, "type")) ? p.getAsString() : null;
            boolean raw = false;
            for (String f : RAW_FIELDS) if (o.has(f)) { raw = true; break; }
            if ((look != null || size != null || raw) && o.get("id") instanceof JsonPrimitive id && id.isString())
                out.put(id.getAsString(), new Hint(look, size, raw ? o : null));
            for (Map.Entry<String, JsonElement> child : o.entrySet()) collectHints(child.getValue(), out);
        } else if (e instanceof com.google.gson.JsonArray a) {
            for (JsonElement child : a) collectHints(child, out);
        }
    }

    private static String str(JsonObject o, String field) { return o.get(field) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null; }

    private Hint hint(PanelNode n) {
        String id = n.common().id();
        return id == null ? null : look.byId().get(id);
    }

    private String lookOf(PanelNode n) {
        Hint h = hint(n);
        return h == null ? null : h.look();
    }

    /**
     * Ids of the elements a plugin marked with the list layout ({@code Ui.Section.list()}, field {@code layout: "list"}
     * in the written document; the shared panel schema ignores the field, so mod and web show a normal section).
     */
    static Set<String> listIds(JsonObject document) {
        Set<String> out = new HashSet<>();
        if (document != null) collectLists(document, out);
        return out;
    }

    private static void collectLists(JsonElement e, Set<String> out) {
        if (e instanceof JsonObject o) {
            if (o.get("layout") instanceof JsonPrimitive p && p.isString() && "list".equals(p.getAsString())
                    && o.get("id") instanceof JsonPrimitive id && id.isString()) out.add(id.getAsString());
            for (Map.Entry<String, JsonElement> child : o.entrySet()) collectLists(child.getValue(), out);
        } else if (e instanceof com.google.gson.JsonArray a) {
            for (JsonElement child : a) collectLists(child, out);
        }
    }

    // ------------------------------------------------------------------ frame

    private Result build(List<String> status) {
        PanelNode.Page page = doc.root();
        double w = m.width(), margin = m.margin(), inner = w - 2 * margin;
        // body in content coordinates (y from 0), clipped and shifted at the end
        double contentH = 0;
        for (PanelNode n : page.children()) {
            if (!n.common().visible()) continue;
            double h = node(n, margin, contentH, inner, null);
            if (h > 0) contentH += h + m.gap();
        }
        List<ScreenWidget> bodyWidgets = new ArrayList<>(body);
        Map<String, Act> bodyActs = new LinkedHashMap<>(acts);
        body.clear();
        // fixed footer nodes (page.footer) in their own row above the hint line
        keys = new WidgetKeys("footer");
        double footerRowH = 0;
        if (page.footer().stream().anyMatch(n -> n.common().visible())) {
            footerRowH = row(page.footer(), margin, 0, inner, PanelNode.Justify.END, false, 0, null);
        }
        if (!look.footerNote().isEmpty() || !look.footerStatus().isEmpty()) {   // 0.74.0: the bottom bar's note left of the buttons, on a raised bar
            double left = margin + inner;
            for (ScreenWidget wd : body) left = Math.min(left, wd.u());
            double barH = Math.max(footerRowH, m.button());
            body.add(0, ScreenWidget.fill(id(), margin - 0.01 * m.s(), -0.004 * m.s(), inner + 0.02 * m.s(), barH + 0.008 * m.s(), RAISE_SOFT));
            double room = Math.max(0.05, left - margin - m.gap() - 0.01 * m.s()), at = margin + 0.01 * m.s();
            if (!look.footerNote().isEmpty()) {
                double nw = look.footerStatus().isEmpty() ? room : Math.min(room * 0.7, textW(look.footerNote().plainText(), m.small()) + 0.01 * m.s());
                add(label(at, 0, nw, barH, colored(DialogDowngrade.component(look.footerNote()), MUTED)).withAlign(ScreenWidget.Align.START).withTextHeight(m.small()));
                at += nw + m.gap();
            }
            if (!look.footerStatus().isEmpty()) {   // panel block: a coloured status segment after the note
                add(label(at, 0, Math.max(0.03, margin + 0.01 * m.s() + room - at), barH,
                        colored(DialogDowngrade.component(look.footerStatus()), tokenColor(look.footerStatusColor(), OK)))
                        .withAlign(ScreenWidget.Align.START).withTextHeight(m.small()));
            }
            footerRowH = barH;
        }
        List<ScreenWidget> footerWidgets = new ArrayList<>(body);
        body.clear();

        double head = m.head() + (empty(page.subtitle()) ? 0 : m.small());
        double foot = m.foot() + (footerRowH > 0 ? footerRowH + m.gap() : 0);
        double bodyMax = m.maxHeight() - head - foot - m.gap();
        double bodyH = Math.max(m.row(), Math.min(bodyMax, contentH));
        double h = head + m.gap() + bodyH + foot;
        double maxScroll = Math.max(0, contentH - bodyH);
        view.scroll = Math.max(0, Math.min(maxScroll, view.scroll));

        List<ScreenWidget> out = new ArrayList<>();
        // header
        keys = new WidgetKeys("header");
        double titleX = margin;
        Material icon = material(page.icon());
        if (icon != null) {
            Object drawn = look.pageHead() != null && icon == Material.PLAYER_HEAD ? texts.head(look.pageHead().id(), look.pageHead().name()) : icon;
            out.add(ScreenWidget.icon(id(), margin, 0.025 * m.s(), 0.06 * m.s(), 0.06 * m.s(), drawn));
            titleX += 0.075 * m.s();
        }
        // 0.74.0 (panel-back): the page's own Back takes Close's place; Core's runtime still goes to a parent screen first
        boolean back = look.back() != null;
        String closeId = back ? ScreenRuntime.BACK_ID : CLOSE;
        Component closeLabel = back ? texts.back() : texts.close();
        double closeW = Math.max(0.2 * m.s(), textW(plain(closeLabel), m.small()) + 0.05 * m.s());
        out.add(ScreenWidget.label(id(), titleX, 0.025 * m.s(), w - titleX - margin - closeW - m.gap(), 0.06 * m.s(),
                colored(DialogDowngrade.component(page.title() == null ? UiText.EMPTY : page.title()), TEXT).decorate(TextDecoration.BOLD)).withAlign(ScreenWidget.Align.START));
        if (!empty(page.subtitle())) {
            out.add(ScreenWidget.label(id(), titleX, 0.085 * m.s(), w - titleX - margin - closeW - m.gap(), m.small(),
                    colored(DialogDowngrade.component(page.subtitle()), MUTED)).withAlign(ScreenWidget.Align.START));
        }
        out.add(new ScreenWidget(closeId, ScreenWidget.Kind.BUTTON, w - margin - closeW, 0.025 * m.s(), closeW, 0.06 * m.s(), closeLabel, true).withTextHeight(m.small()));
        acts.put(closeId, back ? look.back() : new Act.Close());
        // 0.89.0 (calmer look): a thin line inside the margins instead of an edge-to-edge bar
        out.add(ScreenWidget.fill(id(), margin, head, w - 2 * margin, 0.003 * m.s(), FRAME_LINE));

        // body, clipped to its window
        double top = head + m.gap();
        Map<String, Act> shown = new LinkedHashMap<>();
        Set<String> cutRows = new HashSet<>();
        for (ScreenWidget wd : bodyWidgets) {
            double v = wd.v() - view.scroll;
            int dot = wd.id().indexOf('.');
            // a list row ("w12") and its parts ("w12.n0", "w12.v" …) are shown or left out together
            if (dot > 0 && cutRows.contains(wd.id().substring(0, dot))) continue;
            if (v < -1e-6 || v + wd.height() > bodyH + 1e-6) { cutRows.add(wd.id()); continue; }
            out.add(moved(wd, wd.u(), top + v));
            Act a = bodyActs.get(wd.id());
            if (a != null) shown.put(wd.id(), a);
        }
        if (maxScroll > 0) {   // scroll bar on the right edge
            double track = bodyH, thumb = Math.max(0.04 * m.s(), track * bodyH / contentH);
            double at = (track - thumb) * (view.scroll / maxScroll);
            out.add(ScreenWidget.fill(id(), w - margin / 2 - 0.004 * m.s(), top, 0.008 * m.s(), track, 0x60343B47));
            out.add(ScreenWidget.fill(id(), w - margin / 2 - 0.004 * m.s(), top + at, 0.008 * m.s(), thumb, 0xD0E3B04B));
        }

        // footer
        double footTop = h - foot;
        out.add(ScreenWidget.fill(id(), margin, footTop, w - 2 * margin, 0.003 * m.s(), FRAME_LINE));
        for (ScreenWidget wd : footerWidgets) {
            out.add(moved(wd, wd.u(), footTop + m.gap() + wd.v()));
            Act a = acts.get(wd.id());
            if (a != null) shown.put(wd.id(), a);
        }
        Component idle = maxScroll > 0 ? colored(texts.scrollHint(), MUTED) : Component.empty();
        if (maxScroll > 0 && !listRows.isEmpty()) {   // 0.66.0: which list rows are on screen
            int first = 0, last = 0;
            for (int i = 0; i < listRows.size(); i++) {
                double v = listRows.get(i)[0] - view.scroll;
                if (v < -1e-6 || v + listRows.get(i)[1] > bodyH + 1e-6) continue;
                if (first == 0) first = i + 1;
                last = i + 1;
            }
            if (first > 0) idle = idle.append(Component.text("  ·  ").color(TextColor.color(MUTED))).append(colored(texts.rows(first, last, listRows.size()), MUTED));
        }
        Component hint = status.isEmpty() ? idle
                : colored(Component.text(String.join("  ", status)), status.getFirst().startsWith("✖") ? BAD : OK);
        out.add(ScreenWidget.label(HINT, margin, h - m.foot() + 0.016 * m.s(), inner, m.small(), hint).withAlign(ScreenWidget.Align.START));

        shown.put(closeId, acts.get(closeId));
        Map<String, String> regions = new HashMap<>();
        Map<String, PanelMapSpec> shownMaps = new LinkedHashMap<>();
        for (ScreenWidget wd : out) {
            String r = regionOf.get(wd.id());
            if (r != null) regions.put(wd.id(), r);
            PanelMapSpec spec = maps.get(wd.id());
            if (spec != null) shownMaps.put(wd.id(), spec);
        }
        return new Result(new ScreenLayout(w, h, out), shown, hints, hint, maxScroll, Map.copyOf(regions), Map.copyOf(regionMax), Map.copyOf(shownMaps));
    }

    private static ScreenWidget moved(ScreenWidget w, double u, double v) {
        return new ScreenWidget(w.id(), w.kind(), u, v, w.width(), w.height(), w.text(), w.enabled(), w.icon(), w.textHeight(),
                w.fill(), w.align(), w.selected(), w.highlight());
    }

    // ------------------------------------------------------------------ nodes

    /** Lays {@code n} out at {@code (x, y)} with width {@code w}; returns the height it used. */
    private double node(PanelNode n, double x, double y, double w, String form) {
        if (!n.common().visible()) return 0;
        WidgetKeys parent = keys;
        String path = n.id() == null ? parent.path + "!" + parent.child++ : "node#" + n.id();
        keys = new WidgetKeys(path);
        try {
            return drawNode(n, x, y, w, form);
        } finally {
            keys = parent;
        }
    }

    private double drawNode(PanelNode n, double x, double y, double w, String form) {
        boolean on = doc.effectivelyEnabled(n);
        return switch (n) {
            case PanelNode.Heading h when "group".equals(lookOf(h)) -> {   // panel block: small gold group heading
                double lh = GROUP_HEADING * m.s();
                add(ScreenWidget.label(id(), x, y, w, lh, colored(DialogDowngrade.component(h.text()), GOLD).decorate(TextDecoration.BOLD))
                        .withAlign(ScreenWidget.Align.START));
                yield lh;
            }
            case PanelNode.Heading h -> {
                double lh = switch (h.level()) { case 1 -> 0.062; case 2 -> 0.052; default -> 0.046; } * m.s();
                add(ScreenWidget.label(id(), x, y, w, lh, colored(DialogDowngrade.component(h.text()), TEXT).decorate(TextDecoration.BOLD))
                        .withAlign(ScreenWidget.Align.START));
                yield lh;
            }
            case PanelNode.Text t when mapSpec(t) != null -> map(t, mapSpec(t), x, y, w);
            case PanelNode.Text t -> text(t, x, y, w);
            case PanelNode.Kv kv -> kv(kv, x, y, w);
            case PanelNode.Badge b -> {
                double bw = Math.min(w, badgeWidth(b));
                if ("solid".equals(lookOf(b))) {   // 0.74.0: chip in its colour with dark text
                    add(label(x, y, bw, m.text(), DialogDowngrade.component(b.text()).color(TextColor.color(INK)))
                            .withFill(0xF0000000 | color(b.color(), GOLD)).withTextHeight(m.small()));
                    yield m.text();
                }
                if ("tinted".equals(lookOf(b))) {   // panel block: dark chip, coloured text and a thin coloured edge
                    int rgb = color(b.color(), GOLD);
                    add(label(x, y, bw, m.text(), DialogDowngrade.component(b.text()).color(TextColor.color(rgb))).withFill(TINT_FILL).withTextHeight(m.small()));
                    outline(x, y, bw, m.text(), 0xC0000000 | rgb);
                    yield m.text();
                }
                add(label(x, y, bw, m.text(), colored(DialogDowngrade.component(b.text()), color(b.color(), TEXT)))
                        .withFill(RAISE).withTextHeight(m.small()));
                yield m.text();
            }
            case PanelNode.Swatch sw -> {
                double size = Math.max(m.small(), (sw.size() > 0 ? sw.size() : 12) * m.px());
                add(ScreenWidget.fill(id(), x, y, size, size, 0xFF000000 | color(sw.color(), GOLD)));
                yield size;
            }
            case PanelNode.Divider d -> {
                add(ScreenWidget.fill(id(), x, y + m.gap() / 2, w, Math.max(0.003, Math.max(1, d.size()) * 0.003) * m.s(), LINE));
                yield m.gap() + 0.004 * m.s();
            }
            case PanelNode.Spacer sp -> Math.max(0, sp.size()) * m.px();
            case PanelNode.Progress p -> progress(p.label(), p.value(), p.max(), color(p.color(), GOLD), p.height(), x, y, w, empty(p.label()));
            case PanelNode.Timer t -> {
                Component time = Component.text(clock(t.remainingMs(), t.format()));
                if (!t.bar() || t.totalMs() <= 0) {
                    add(label(x, y, w, m.text(), colored(time, TEXT)).withAlign(ScreenWidget.Align.START));
                    yield m.text();
                }
                yield progress(UiText.plain(clock(t.remainingMs(), t.format())), t.remainingMs(), t.totalMs(), GOLD, 0, x, y, w, false);
            }
            case PanelNode.ItemNode i -> item(i, x, y, on);
            case PanelNode.Image img -> image(img, x, y, w);
            case PanelNode.Section sec -> section(sec, x, y, w, form);
            case PanelNode.Box box -> box(box, x, y, w, form);
            case PanelNode.Grid g -> grid(g, x, y, w, form);
            case PanelNode.Tabs t -> tabs(t, x, y, w, form);
            case PanelNode.Table t -> table(t, x, y, w, on);
            case PanelNode.ListView l -> list(l, x, y, w, on);
            case PanelNode.Button b -> button(b, x, y, w, on);
            case PanelNode.Toggle t -> "switch".equals(lookOf(t)) ? switchToggle(t, x, y, w, on, form) : toggle(t, x, y, w, on, form);
            case PanelNode.Slider s -> number(s.id(), s.label(), s.min(), s.max(), s.step(), s.value(), s.format(), s.decimals(), x, y, w, on, form);
            case PanelNode.NumberField s -> "compact".equals(lookOf(s)) ? compactNumber(s, x, y, w, on, form)
                    : number(s.id(), s.label(), s.min(), s.max(), s.step(), s.value(), null, s.decimals(), x, y, w, on, form);
            case PanelNode.Select s -> "chips".equals(lookOf(s)) || "chips-inline".equals(lookOf(s)) ? chips(s, x, y, w, on, form) : select(s, x, y, w, on, form);
            case PanelNode.Input i -> input(i, x, y, w, on, form);
            case PanelNode.Form f -> form(f, x, y, w, on);
            case PanelNode.Unsupported u -> {
                add(label(x, y, w, m.text(), colored(Component.text("[" + u.type() + "]"), MUTED)).withAlign(ScreenWidget.Align.START));
                yield m.text();
            }
            case PanelNode.Page p -> col(p.children(), x, y, w, 0, form);
        };
    }

    /** Preferred width of elements that keep their own size in a row; -1 = takes a share of the free width. */
    private double pref(PanelNode n) {
        PanelNode.Size size = n.common().width();
        if (size != null && size.kind() == PanelNode.Size.Kind.PX) return size.value() * m.px();
        if (size != null && size.kind() == PanelNode.Size.Kind.FILL) return -1;
        return switch (n) {
            case PanelNode.Button b -> buttonWidth(b);
            case PanelNode.Badge b -> badgeWidth(b);
            case PanelNode.ItemNode i -> itemSize(i);
            case PanelNode.Swatch sw -> Math.max(m.small(), (sw.size() > 0 ? sw.size() : 12) * m.px());
            case PanelNode.Spacer sp -> Math.max(0, sp.size()) * m.px();
            case PanelNode.Heading h when "group".equals(lookOf(h)) -> textW(h.text().plainText(), GROUP_HEADING * m.s()) * BOLD_WIDTH + 0.02 * m.s();
            case PanelNode.Heading h -> textW(h.text().plainText(), 0.052 * m.s()) + 0.02 * m.s();
            case PanelNode.Toggle t when "switch".equals(lookOf(t)) -> (t.label().plainText().isBlank() ? 0 : textW(t.label().plainText(), m.text()) + 0.02 * m.s()) + SWITCH_W * m.s();
            case PanelNode.Toggle t -> textW("■ " + t.label().plainText(), m.text()) + 0.05 * m.s();
            case PanelNode.NumberField f when "compact".equals(lookOf(f)) -> (2 * COMPACT_BUTTON + COMPACT_VALUE) * m.s();
            case PanelNode.Text t when mapSpec(t) != null -> mapSpec(t).cols() * MAP_TILE_PX * m.px();
            default -> -1;
        };
    }

    private double col(List<PanelNode> children, double x, double y, double w, int gapPx, String form) {
        double gap = gapPx > 0 ? gapPx * m.px() : m.gap(), at = 0;
        boolean first = true;
        for (PanelNode c : children) {
            if (!c.common().visible()) continue;
            double h = node(c, x, y + at + (first ? 0 : gap), w, form);
            if (h <= 0) continue;
            at += h + (first ? 0 : gap);
            first = false;
        }
        return at;
    }

    private double row(List<PanelNode> children, double x, double y, double w, PanelNode.Justify justify, boolean wrap, int gapPx, String form) {
        return row(children, x, y, w, justify, wrap, gapPx, form, false);
    }

    /** @param center 0.74.0: children of different heights are centred vertically on the line (list rows, bars) */
    private double row(List<PanelNode> children, double x, double y, double w, PanelNode.Justify justify, boolean wrap, int gapPx, String form, boolean center) {
        double gap = gapPx > 0 ? gapPx * m.px() : m.gap();
        List<PanelNode> items = children.stream().filter(c -> c.common().visible()).toList();
        if (items.isEmpty()) return 0;
        // split into lines when wrapping and the fixed widths do not fit
        List<List<PanelNode>> lines = new ArrayList<>();
        List<PanelNode> line = new ArrayList<>();
        double used = 0;
        // 0.88.4 (GUI matrix): a row of buttons that is wider than the panel wraps instead of squeezing every button until
        // its label is cut (Rails at 1280x720: "Re…" for Refresh, "Favorit…"). Other rows keep their single line.
        if (!wrap && items.size() > 1 && items.stream().allMatch(c -> c instanceof PanelNode.Button && pref(c) >= 0)) {
            double total = gap * (items.size() - 1);
            for (PanelNode c : items) total += pref(c);
            wrap = total > w;
        }
        for (PanelNode c : items) {
            double p = pref(c);
            double need = (p < 0 ? 0.25 * m.s() : p) + (line.isEmpty() ? 0 : gap);
            if (wrap && !line.isEmpty() && used + need > w) { lines.add(line); line = new ArrayList<>(); used = 0; need -= gap; }
            line.add(c);
            used += need;
        }
        lines.add(line);
        double at = 0;
        for (List<PanelNode> l : lines) {
            at += rowLine(l, x, y + at, w, justify, gap, form, center);
            if (l != lines.getLast()) at += gap;
        }
        return at;
    }

    private double rowLine(List<PanelNode> items, double x, double y, double w, PanelNode.Justify justify, double gap, String form, boolean center) {
        double fixed = 0, weight = 0;
        double[] widths = new double[items.size()];
        for (int i = 0; i < items.size(); i++) {
            PanelNode c = items.get(i);
            PanelNode.Size size = c.common().width();
            double p = size != null && size.kind() == PanelNode.Size.Kind.PERCENT ? w * size.value() / 100.0 : pref(c);
            widths[i] = p;
            if (p >= 0) fixed += p; else weight += Math.max(1, c.common().grow());
        }
        double free = w - fixed - gap * (items.size() - 1);
        if (free < 0 && fixed > 0) {   // too wide: shrink the fixed ones
            double k = Math.max(0.1, (w - gap * (items.size() - 1)) / fixed);
            for (int i = 0; i < widths.length; i++) if (widths[i] >= 0) widths[i] *= k;
            free = 0;
        }
        double total = 0;
        for (int i = 0; i < widths.length; i++) {
            if (widths[i] < 0) widths[i] = weight > 0 ? Math.max(0.05, free * Math.max(1, items.get(i).common().grow()) / weight) : 0.05;
            total += widths[i];
        }
        total += gap * (items.size() - 1);
        double start = x, between = gap;
        if (weight == 0 && justify != null) {
            double rest = Math.max(0, w - total);
            switch (justify) {
                case CENTER -> start += rest / 2;
                case END -> start += rest;
                case BETWEEN -> between = items.size() > 1 ? gap + rest / (items.size() - 1) : gap;
                default -> { }
            }
        }
        double height = 0, at = start;
        int[] from = new int[items.size()], to = new int[items.size()];
        double[] heights = new double[items.size()];
        for (int i = 0; i < items.size(); i++) {
            from[i] = body.size();
            heights[i] = node(items.get(i), at, y, widths[i], form);
            to[i] = body.size();
            height = Math.max(height, heights[i]);
            at += widths[i] + between;
        }
        if (center) {
            for (int i = 0; i < items.size(); i++) {
                double dy = (height - heights[i]) / 2;
                if (dy <= 1e-9) continue;
                for (int k = from[i]; k < to[i]; k++) { ScreenWidget wd = body.get(k); body.set(k, moved(wd, wd.u(), wd.v() + dy)); }
            }
        }
        return height;
    }

    private double grid(PanelNode.Grid g, double x, double y, double w, String form) {
        double gap = g.gap() > 0 ? g.gap() * m.px() : m.gap();
        int cols = g.columns() > 0 ? g.columns() : Math.max(1, (int) Math.floor((w + gap) / (g.cell() * m.px() + gap)));
        double cell = (w - gap * (cols - 1)) / cols;
        List<PanelNode> items = g.children().stream().filter(c -> c.common().visible()).toList();
        double at = 0;
        for (int r = 0; r * cols < items.size(); r++) {
            double h = 0;
            for (int c = 0; c < cols && r * cols + c < items.size(); c++) {
                h = Math.max(h, node(items.get(r * cols + c), x + c * (cell + gap), y + at, cell, form));
            }
            at += h + gap;
        }
        return Math.max(0, at - gap);
    }

    private double section(PanelNode.Section sec, double x, double y, double w, String form) {
        String key = sec.id() != null ? sec.id() : "s#" + sections;
        sections++;
        if (sec.id() != null && lists.contains(sec.id())) return listSection(sec, key, x, y, w, form);
        boolean collapsed = sec.collapsible() && (sec.collapsed() ? !view.expanded.contains(key) : view.collapsed.contains(key));
        int backdrop = body.size();
        Hint secHint = hint(sec);
        boolean framed = secHint != null && "variant".equals(secHint.field("frame"));   // panel block: full coloured frame
        boolean card = sec.variant() == PanelNode.Section.Variant.CARD || framed;
        int accent = switch (sec.variant()) { case NOTICE -> GOLD; case WARN -> WARN; case ERROR -> BAD; default -> 0; };
        double pad = card || accent != 0 ? 0.02 * m.s() : 0;
        double at = pad;
        if (!sec.title().isEmpty() || sec.collapsible()) {
            Component title = colored(DialogDowngrade.component(sec.title()), MUTED);
            if (sec.collapsible()) {
                String bid = id();
                add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x + pad, y + at, w - 2 * pad, m.text(),
                        Component.text(collapsed ? "▸ " : "▾ ").color(TextColor.color(GOLD)).append(title), true)
                        .withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT).withAlign(ScreenWidget.Align.START));
                acts.put(bid, new Act.Toggle(key));
            } else {
                add(label(x + pad, y + at, w - 2 * pad, m.text(), title).withAlign(ScreenWidget.Align.START));
            }
            at += m.text() + m.gap() / 2;
        }
        if (!collapsed) at += col(sec.children(), x + pad, y + at, w - 2 * pad, 0, form);
        at += pad;
        if (framed) {
            body.add(backdrop, ScreenWidget.fill(id(), x, y, w, at, CARD_PANE));
            outline(x, y, w, at, 0xFF000000 | (accent != 0 ? accent : LINE & 0xFFFFFF));
            return at;
        }
        if (card) body.add(backdrop, ScreenWidget.fill(id(), x, y, w, at, CARD));
        if (accent != 0) body.add(backdrop, ScreenWidget.fill(id(), x, y, 0.006 * m.s(), at, 0xFF000000 | accent));
        return at;
    }

    private double tabs(PanelNode.Tabs t, double x, double y, double w, String form) {
        String key = t.id() == null ? "" : t.id();
        String chosen = view.tabs.get(key);
        String sel = chosen != null && t.tabs().stream().anyMatch(tab -> tab.id().equals(chosen)) ? chosen
                : t.selected() != null ? t.selected() : t.tabs().isEmpty() ? null : t.tabs().getFirst().id();
        double at = x, h = m.button();
        for (PanelNode.Tabs.Tab tab : t.tabs()) {
            Component label = DialogDowngrade.component(tab.label());
            if (tab.badge() != null && !tab.badge().isEmpty()) label = label.append(Component.text(" " + tab.badge().plainText()).color(TextColor.color(MUTED)));
            double tw = Math.min(w - (at - x), textW(plain(label), m.small()) + 0.05 * m.s());
            if (tw <= 0.02) break;
            String bid = id();
            add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, at, y, tw, h, label, true).withTextHeight(m.small()).withSelected(tab.id().equals(sel)));
            acts.put(bid, new Act.Tab(key, tab.id(), tab.lazy()));
            at += tw + m.gap() / 2;
        }
        double used = h + m.gap();
        for (PanelNode.Tabs.Tab tab : t.tabs()) {
            if (tab.id().equals(sel)) used += col(tab.children(), x, y + used, w, 0, form);
        }
        return used;
    }

    private double text(PanelNode.Text t, double x, double y, double w) {
        int rgb = switch (t.style()) { case MUTED -> MUTED; case OK -> OK; case WARN -> WARN; case ERROR -> BAD; default -> TEXT; };
        Hint hint = hint(t);
        double lh = hint != null && "small".equals(hint.size()) ? m.small() : m.text();
        boolean code = hint != null && "code".equals(hint.look());
        UiText caption = hint == null ? UiText.EMPTY : hint.text("caption");
        if (!caption.isEmpty()) {   // panel block: a muted caption on the same line, the text (or code box) right of it
            double cw = Math.min(w * 0.4, textW(caption.plainText(), lh) + 0.02 * m.s());
            add(label(x, y + (code ? 0.006 * m.s() : 0), cw, lh, colored(DialogDowngrade.component(caption), MUTED)).withAlign(ScreenWidget.Align.START));
            x += cw;
            w -= cw;
        }
        double inset = code ? 0.012 * m.s() : 0;
        int backdrop = body.size();
        String translate = hint == null ? null : hint.field("translate");
        if (translate != null && !t.lines().isEmpty()) {   // screen-vanilla-text: the client translates, English is the fallback
            UiText english = t.lines().getFirst();
            Component shown = Component.translatable(translate, english.plainText());
            Integer own = english.segments().isEmpty() ? null : english.segments().getFirst().color();
            shown = own != null ? shown.color(TextColor.color(own & 0xFFFFFF)) : colored(shown, rgb);
            add(label(x + inset, y + inset / 2, w - 2 * inset, lh, shown).withAlign(ScreenWidget.Align.START));
            if (code) { body.add(backdrop, ScreenWidget.fill(id(), x, y, w, lh + inset, CODE_BOX)); return lh + inset; }
            return lh;
        }
        double at = 0;
        int count = 0, max = t.maxLines() > 0 ? t.maxLines() : Integer.MAX_VALUE;
        outer:
        for (UiText line : t.lines()) {
            List<Component> parts = t.wrap() ? wrap(line, w - 2 * inset, lh) : List.of(DialogDowngrade.component(line));
            for (Component part : parts) {
                if (count++ >= max) break outer;
                add(label(x + inset, y + inset / 2 + at, w - 2 * inset, lh, colored(part, rgb)).withAlign(ScreenWidget.Align.START));
                at += lh;
            }
        }
        if (code && at > 0) {   // 0.74.0: inset box for an API call or a command line
            body.add(backdrop, ScreenWidget.fill(id(), x, y, w, at + inset, CODE_BOX));
            return at + inset;
        }
        return at;
    }

    /** 0.76.0 (panel-map): the situation map of a {@code text} element with the {@code map} look, or null. */
    private PanelMapSpec mapSpec(PanelNode.Text t) {
        Hint h = hint(t);
        if (h == null || !"map".equals(h.look()) || h.raw() == null) return null;
        return PanelMapSpec.fromJson(h.raw().get("map"));
    }

    /**
     * 0.76.0 (panel-map): a map widget of {@code tiles x MAP_TILE_PX} GUI pixels, shrunk to the column, with square pixels. Its
     * placeholder text (floating screens, no map support) and its hover hint are the element's fallback lines.
     */
    private double map(PanelNode.Text t, PanelMapSpec spec, double x, double y, double w) {
        ScreenWidget.MapGrid grid = spec.grid();
        double mw = Math.min(w, spec.cols() * MAP_TILE_PX * m.px()), mh = mw * grid.pixelHeight() / grid.pixelWidth();
        Component lines = Component.empty();
        boolean first = true;
        for (UiText line : t.lines()) {
            if (!first) lines = lines.append(Component.newline());
            lines = lines.append(colored(DialogDowngrade.component(line), TEXT));
            first = false;
        }
        String wid = PanelMapSpec.widgetId(t.id(), grid);
        add(ScreenWidget.map(wid, x, y, mw, mh, grid, lines).withTextHeight(m.small()));
        hints.put(wid, lines);
        maps.put(wid, spec);
        return mh;
    }

    /** 0.89.0: the key column of a key/value block is never narrower than this text (about nine letters). */
    static final String KV_KEY_MIN_TEXT = "000000000";

    /**
     * 0.89.0 (GUI matrix 480 px, Worlds "Generat…"): the key column holds the widest key WHOLE, label padding
     * included, and never falls below the width of {@link #KV_KEY_MIN_TEXT}, so short keys elsewhere in the block
     * cannot squeeze it to the last pixel. {@code gap} is the space kept before the value column.
     */
    static double kvKeyWidth(List<Double> keyTextWidths, double minTextWidth, double gap) {
        double widest = minTextWidth;
        for (double t : keyTextWidths) widest = Math.max(widest, t);
        return ScreenRuntime.startLabelBox(widest) + gap;
    }

    private double kv(PanelNode.Kv kv, double x, double y, double w) {
        double keyW = kv.keyWidth() > 0 ? kv.keyWidth() * m.px() : 0;
        if (keyW <= 0) keyW = kvKeyWidth(kv.rows().stream().map(r -> textW(r.key().plainText(), m.text())).toList(),
                textW(KV_KEY_MIN_TEXT, m.text()), 0.03 * m.s());
        keyW = Math.min(w * 0.5, keyW);
        boolean end = "end".equals(lookOf(kv));   // panel block: values right-aligned at the card edge
        double at = 0;
        for (PanelNode.Kv.KvRow r : kv.rows()) {
            add(label(x, y + at, keyW, m.text(), colored(DialogDowngrade.component(r.key()), MUTED)).withAlign(ScreenWidget.Align.START));
            ScreenWidget value = label(x + keyW, y + at, w - keyW, m.text(), colored(DialogDowngrade.component(r.value()), TEXT))
                    .withAlign(end ? ScreenWidget.Align.END : ScreenWidget.Align.START);
            add(value);
            if (!r.tooltip().isEmpty()) hints.put(value.id(), tooltip(r.tooltip()));
            at += m.text();
        }
        return at;
    }

    private double progress(UiText label, double value, double max, int rgb, int heightPx, double x, double y, double w, boolean numbers) {
        double at = 0;
        if (!label.isEmpty() || numbers) {
            if (!label.isEmpty()) add(label(x, y, w * 0.7, m.small(), colored(DialogDowngrade.component(label), MUTED)).withAlign(ScreenWidget.Align.START));
            if (numbers) add(label(x + w * 0.5, y, w * 0.5, m.small(), Component.text(fmt(value) + " / " + fmt(max)).color(TextColor.color(MUTED))).withAlign(ScreenWidget.Align.END));
            at += m.small() + 0.006 * m.s();
        }
        double bar = Math.max(0.014 * m.s(), (heightPx > 0 ? heightPx : 8) * m.px());
        add(ScreenWidget.fill(id(), x, y + at, w, bar, RAISE));
        double share = max > 0 ? Math.max(0, Math.min(1, value / max)) : 0;
        if (share > 0) add(ScreenWidget.fill(id(), x, y + at, w * share, bar, 0xF0000000 | rgb));
        return at + bar;
    }

    private double itemSize(PanelNode.ItemNode i) {
        Hint h = hint(i);
        int px = h == null ? 0 : h.number("px");   // panel block: screen size 16..64 px (a player card's face)
        if (px >= 16 && px <= 64) return Math.max(m.row(), px * m.px() * 1.4);
        return Math.max(m.row(), (i.size() > 0 ? i.size() : 16) * m.px() * 1.4);
    }

    private double item(PanelNode.ItemNode i, double x, double y, boolean on) {
        double size = itemSize(i);
        if (i.action() && i.id() != null) {
            String bid = id();
            add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y, size, size, "", on).withFill(i.slot() ? RAISE : ScreenWidget.FILL_NONE).withHighlight(ROW_LIT));
            acts.put(bid, new Act.Action(i.id(), KIND_CLICK, "", null, null));
            if (!i.common().tooltip().isEmpty()) hints.put(bid, tooltip(i.common().tooltip()));
        } else if (i.slot()) {
            add(ScreenWidget.fill(id(), x, y, size, size, RAISE));
        }
        Material mat = material(i.icon());
        Hint h = hint(i);
        String head = h == null ? null : h.field("head");
        Object drawn = mat == Material.PLAYER_HEAD && head != null ? texts.head(head, h.field("headName")) : mat == null ? Material.BARRIER : mat;
        if (drawn instanceof Material plain && i.icon() != null && i.icon().base() != null && i.icon().base().model() != null)
            drawn = modelled(plain, i.icon().base().model());   // own item models (item_model) show as the real item
        add(ScreenWidget.icon(id(), x + size * 0.12, y + size * 0.12, size * 0.76, size * 0.76, drawn));
        if (i.icon() != null && i.icon().count() > 1) {
            add(label(x, y + size * 0.6, size * 0.95, size * 0.38, Component.text(Integer.toString(i.icon().count())).color(TextColor.color(TEXT))).withAlign(ScreenWidget.Align.END));
        }
        return size;
    }

    private double image(PanelNode.Image img, double x, double y, double w) {
        Material mat = img.src() != null && img.src().kind() == PanelNode.Image.Source.Kind.SPRITE ? spriteMaterial(img.src().value()) : null;
        if (mat != null) {
            double size = Math.min(w, Math.max(m.row(), img.height() * m.px()));
            add(ScreenWidget.icon(id(), x, y, size, size, mat));
            return size;
        }
        if (img.alt() == null || img.alt().isEmpty()) return 0;
        add(label(x, y, w, m.text(), colored(DialogDowngrade.component(img.alt()), MUTED)).withAlign(ScreenWidget.Align.START));
        return m.text();
    }

    // ------------------------------------------------------------------ list layout (0.66.0)

    /**
     * A section with the list layout: its title as a full-width heading row, then one row per setting with the name on
     * the left, the current value on the right and the description (or the first tooltip line) under the name. The whole
     * row is the click target with the meaning the control had: a toggle flips, a choice steps to the next option (right
     * click: previous), a slider goes one step up (right click: down), number and text fields open the typing dialog,
     * a button runs its action. Other elements keep their normal look inside the section.
     */
    private double listSection(PanelNode.Section sec, String key, double x, double y, double w, String form) {
        ScreenListLayout.Sizes z = new ScreenListLayout.Sizes(m.s());
        boolean collapsed = sec.collapsible() && (sec.collapsed() ? !view.expanded.contains(key) : view.collapsed.contains(key));
        double at = 0;
        if (!sec.title().isEmpty() || sec.collapsible()) {
            Component title = DialogDowngrade.component(sec.title());
            if (sec.collapsible()) title = Component.text(collapsed ? "▸ " : "▾ ").append(title);
            String hid = id();
            at += place(ScreenListLayout.Row.heading(hid, title, null, sec.collapsible()), x, y + at, w);
            if (sec.collapsible()) acts.put(hid, new Act.Toggle(key));
        }
        if (collapsed) return at;
        for (PanelNode c : sec.children()) {
            if (!c.common().visible()) continue;
            if (repeats(c, sec)) continue;   // 0.89.0: a note that only repeats the heading or a setting's name
            boolean on = doc.effectivelyEnabled(c);
            String rid = c.id() == null ? id() : "list#" + c.id().replace('.', '|');
            ListEntry entry = listEntry(c, rid, on, form);
            if (entry == null) {
                double h = node(c, x + z.inset(), y + at, w - 2 * z.inset(), form);
                if (h > 0) at += h + m.gap() / 2;
                continue;
            }
            double h = place(entry.row(), x, y + at, w);
            listRows.add(new double[] { y + at, h - z.gap() });
            if (entry.act() != null && on) acts.put(rid, entry.act());
            Component help = entry.help() == null ? Component.empty() : texts.listHelp(entry.help());
            Component hint = entry.row().name().colorIfAbsent(TextColor.color(TEXT));
            if (entry.row().value() != null) hint = hint.append(Component.text(": ").color(TextColor.color(MUTED))).append(entry.row().value());
            if (entry.tip() != null) hint = hint.append(Component.text(" – ").color(TextColor.color(MUTED))).append(colored(entry.tip(), MUTED));
            if (!plain(help).isEmpty()) hint = hint.append(Component.text("  ·  ").color(TextColor.color(MUTED))).append(colored(help, MUTED));
            hints.put(rid, hint);
            at += h;
        }
        return at;
    }

    /**
     * 0.89.0 (simpler settings lists): true for a muted one-line text in a list section that says the same as the section
     * title or as the name of a setting in it (the Settings screen showed "Receive trade chat" three times per entry).
     */
    static boolean repeats(PanelNode c, PanelNode.Section sec) {
        if (!(c instanceof PanelNode.Text t) || t.style() != PanelNode.Text.TextStyle.MUTED || t.lines().size() != 1) return false;
        Component line = DialogDowngrade.component(t.lines().getFirst());
        if (!sec.title().isEmpty() && ScreenListLayout.same(line, DialogDowngrade.component(sec.title()))) return true;
        for (PanelNode other : sec.children()) {
            UiText name = switch (other) {
                case PanelNode.Toggle x -> x.label();
                case PanelNode.Slider x -> x.label();
                case PanelNode.NumberField x -> x.label();
                case PanelNode.Select x -> x.label();
                case PanelNode.Input x -> x.label();
                default -> null;
            };
            if (name != null && !name.isEmpty() && ScreenListLayout.same(line, DialogDowngrade.component(name))) return true;
        }
        return false;
    }

    /**
     * 0.89.0 (simpler lists): a button caption written like a chat link, "[Not now]", is shown as "Not now" in a list row;
     * the row itself already reads as a button. The first colour of the caption is kept (list rows draw plain text).
     */
    static Component unbracketed(Component label) {
        String plain = ScreenListLayout.plainText(label).strip();
        if (plain.length() < 3 || plain.charAt(0) != '[' || plain.charAt(plain.length() - 1) != ']' || plain.indexOf(']') != plain.length() - 1) return label;
        String inner = plain.substring(1, plain.length() - 1).strip();
        return inner.isEmpty() ? label : Component.text(inner).color(ScreenListLayout.firstColor(label));
    }

    private record ListEntry(ScreenListLayout.Row row, Act act, String help, Component tip) {}

    private double place(ScreenListLayout.Row row, double x, double y, double w) {
        ScreenListLayout.Placed placed = ScreenListLayout.place(row, x, y, w, new ScreenListLayout.Sizes(m.s()));
        body.addAll(placed.widgets());
        return placed.height();
    }

    /** The list row of a control, or null when the element keeps its normal look. */
    private ListEntry listEntry(PanelNode n, String rid, boolean on, String form) {
        return switch (n) {
            case PanelNode.Toggle t -> {
                boolean value = form != null && view.form.get(t.id()) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : t.value();
                Component desc = t.description() != null && !t.description().isEmpty() ? DialogDowngrade.component(t.description()) : firstTip(t.common().tooltip());
                Act act = form != null ? new Act.FormSet(t.id(), new JsonPrimitive(!value), null) : new Act.Action(t.id(), KIND_CHANGE, Boolean.toString(!value), null, null);
                yield new ListEntry(row(rid, DialogDowngrade.component(t.label()), value ? texts.on() : texts.off(), desc, on), act, null, allTips(t.common().tooltip(), desc));
            }
            case PanelNode.Slider s -> numberEntry(rid, s.id(), s.label(), s.min(), s.max(), s.step(), s.value(), s.format(), s.decimals(), s.common().tooltip(), on, form, false);
            case PanelNode.NumberField s -> numberEntry(rid, s.id(), s.label(), s.min(), s.max(), s.step(), s.value(), null, s.decimals(), s.common().tooltip(), on, form, true);
            case PanelNode.Select s -> {
                if (s.options().isEmpty()) yield null;
                String value = form != null && view.form.get(s.id()) instanceof JsonPrimitive p && p.isString() ? p.getAsString()
                        : s.value() != null ? s.value() : s.options().getFirst().id();
                int current = 0;
                for (int i = 0; i < s.options().size(); i++) if (s.options().get(i).id().equals(value)) current = i;
                String nextId = s.options().get((current + 1) % s.options().size()).id();
                String prevId = s.options().get((current - 1 + s.options().size()) % s.options().size()).id();
                Act act = form != null ? new Act.FormSet(s.id(), new JsonPrimitive(nextId), new JsonPrimitive(prevId))
                        : new Act.Action(s.id(), KIND_CHANGE, json(nextId), json(prevId), null);
                Component shown = colored(DialogDowngrade.component(s.options().get(current).label()), GOLD);
                Component desc = firstTip(s.common().tooltip());
                yield new ListEntry(row(rid, DialogDowngrade.component(s.label()), shown, desc, on), act, s.options().size() > 1 ? "choice" : null,
                        allTips(s.common().tooltip(), desc));
            }
            case PanelNode.Input i -> {
                String value = form != null && view.form.get(i.id()) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : i.value() == null ? "" : i.value();
                Component shown = value.isEmpty()
                        ? colored(i.placeholder() == null || i.placeholder().isEmpty() ? Component.text("–") : DialogDowngrade.component(i.placeholder()), MUTED)
                        : Component.text(value).color(TextColor.color(TEXT));
                Component desc = firstTip(i.common().tooltip());
                Act act = new Act.Edit(i.id(), i.label(), value, i.maxLength() > 0 ? i.maxLength() : 256, form, i.search(), false);
                yield new ListEntry(row(rid, DialogDowngrade.component(i.label()), shown, desc, on), act, "type", allTips(i.common().tooltip(), desc));
            }
            case PanelNode.Button b -> {
                Act act = switch (b.target()) {
                    case PanelNode.Button.Act a -> new Act.Action(b.id(), KIND_CLICK, "", null, confirm(b.confirm()));
                    case PanelNode.Button.Navigate nav -> new Act.Navigate(nav.panel(), nav.arg());
                    case PanelNode.Button.Web web -> new Act.Web(web.link().module(), web.link().page());
                };
                Component label = unbracketed(DialogDowngrade.component(b.label().isEmpty() ? UiText.plain(b.id() == null ? "?" : b.id()) : b.label()));
                Component desc = firstTip(b.common().tooltip());
                yield new ListEntry(new ScreenListLayout.Row(rid, false, material(b.icon()), label, Component.text("›").color(TextColor.color(GOLD)), desc, on),
                        act, null, allTips(b.common().tooltip(), desc));
            }
            default -> null;
        };
    }

    private ListEntry numberEntry(String rid, String elementId, UiText label, double min, double max, double step, double value, String format, int decimals,
                                  List<UiText> tooltip, boolean on, String form, boolean typed) {
        double v = form != null && view.form.get(elementId) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : value;
        double s = step > 0 ? step : 1;
        double up = clamp(v + s, min, max), down = clamp(v - s, min, max);
        String shown = format != null && format.contains("{v}") ? format.replace("{v}", fmt(v, decimals)) : fmt(v, decimals);
        Act act;
        if (form != null) act = new Act.FormSet(elementId, new JsonPrimitive(up), new JsonPrimitive(down));
        else if (typed) act = new Act.Edit(elementId, label, fmt(v, decimals), 32, null, false, true);
        else act = new Act.Action(elementId, KIND_CHANGE, num(up), num(down), null);
        Component desc = firstTip(tooltip);
        return new ListEntry(row(rid, DialogDowngrade.component(label), Component.text(shown).color(TextColor.color(GOLD)), desc, on), act,
                typed && form == null ? "type" : "number", allTips(tooltip, desc));
    }

    private static ScreenListLayout.Row row(String id, Component name, Component value, Component description, boolean on) {
        return ScreenListLayout.Row.entry(id, null, name, value, description, on);
    }

    private static Component firstTip(List<UiText> tooltip) {
        return tooltip == null || tooltip.isEmpty() ? null : DialogDowngrade.component(tooltip.getFirst());
    }

    /** All tooltip lines for the hover line when there are several; else the description. */
    private static Component allTips(List<UiText> tooltip, Component description) {
        if (tooltip != null && tooltip.size() > 1) return tooltip(tooltip);
        return description;
    }

    // ------------------------------------------------------------------ tables and lists

    private double table(PanelNode.Table t, double x, double y, double w, boolean on) {
        int cols = t.columns().size();
        if (cols == 0) return 0;
        double[] widths = new double[cols];
        double fixed = 0;
        int flex = 0;
        for (int c = 0; c < cols; c++) {
            PanelNode.Size size = t.columns().get(c).width();
            double v = size == null ? -1 : switch (size.kind()) {
                case PX -> size.value() * m.px();
                case PERCENT -> w * size.value() / 100.0;
                default -> -1;
            };
            widths[c] = v;
            if (v >= 0) fixed += v; else flex++;
        }
        double free = Math.max(0, w - fixed);
        for (int c = 0; c < cols; c++) if (widths[c] < 0) widths[c] = flex > 0 ? free / flex : 0;
        double total = 0;
        for (double cw : widths) total += cw;
        if (total > w) for (int c = 0; c < cols; c++) widths[c] *= w / total;

        String key = t.id() == null ? "" : t.id();
        double at = 0, hh = m.text();
        // header
        double cx = x;
        for (int c = 0; c < cols; c++) {
            PanelNode.Table.Column col = t.columns().get(c);
            Component label = colored(DialogDowngrade.component(col.label()), MUTED);
            boolean sorted = t.sort() != null && col.id().equals(t.sort().column());
            if (sorted) label = label.append(Component.text(t.sort().descending() ? " ▼" : " ▲").color(TextColor.color(GOLD)));
            ScreenWidget.Align align = align(col.align());
            if (col.sortable() && t.paging() != null && t.id() != null && on) {
                String bid = id();
                add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, cx, y, widths[c], hh, label, true)
                        .withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT).withAlign(align).withTextHeight(m.small()));
                boolean desc = sorted && !t.sort().descending();
                acts.put(bid, new Act.Action(t.id(), KIND_SORT, sortJson(col.id(), desc), sortJson(col.id(), !desc), null));
            } else {
                add(label(cx, y, widths[c], hh, label).withAlign(align).withTextHeight(m.small()));
            }
            cx += widths[c];
        }
        at += hh;
        add(ScreenWidget.fill(id(), x, y + at, w, 0.004 * m.s(), LINE));
        at += 0.006 * m.s();

        if (t.rows().isEmpty()) {
            Component empty = t.empty() == null || t.empty().isEmpty() ? Component.text("–") : DialogDowngrade.component(t.empty());
            add(label(x, y + at, w, m.text(), colored(empty, MUTED)));
            at += m.text();
        }
        boolean selectable = t.select() == PanelNode.SelectMode.SINGLE && t.id() != null;
        String selected = view.chosen.getOrDefault(key, t.selected());
        double rowH = m.row() * Math.max(1, Math.min(3, t.rowLines()));
        int index = 0;
        WidgetKeys tableKeys = keys;
        for (PanelNode.Table.Row r : t.rows()) {
            keys = new WidgetKeys(tableKeys.path + "@" + r.key());
            boolean picked = r.key().equals(selected);
            int fill = RAISE_SOFT;   // 0.89.0: one row colour (no zebra stripes); rows are told apart by their small gap
            index++;
            String rowId = id();
            if (selectable) {
                add(new ScreenWidget(rowId, ScreenWidget.Kind.BUTTON, x, y + at, w, rowH - 0.004 * m.s(), "", on).withFill(picked ? RAISE : fill).withHighlight(ROW_LIT));
                acts.put(rowId, new Act.Action(t.id(), KIND_SELECT, json(r.key()), null, null));
            } else {
                add(ScreenWidget.fill(rowId, x, y + at, w, rowH - 0.004 * m.s(), picked ? RAISE : fill));
            }
            if (picked) add(ScreenWidget.fill(id(), x, y + at, 0.006 * m.s(), rowH - 0.004 * m.s(), 0xFF000000 | GOLD));
            if (!r.tooltip().isEmpty()) hints.put(rowId, tooltip(r.tooltip()));
            cx = x;
            for (int c = 0; c < cols && c < r.cells().size(); c++) {
                PanelNode.Table.Cell cell = r.cells().get(c);
                double cy = y + at + (rowH - m.text()) / 2 - 0.002 * m.s();
                switch (cell) {
                    case PanelNode.Table.TextCell tc -> add(label(cx + 0.01 * m.s(), cy, widths[c] - 0.02 * m.s(), m.text(),
                            colored(DialogDowngrade.component(tc.text()), picked ? GOLD : TEXT)).withAlign(align(t.columns().get(c).align())));
                    case PanelNode.Table.NodeCell nc -> {
                        double ny = y + at + Math.max(0, (rowH - m.button()) / 2) - 0.002 * m.s();
                        node(nc.node(), cx + 0.01 * m.s(), ny, widths[c] - 0.02 * m.s(), null);
                    }
                }
                cx += widths[c];
            }
            at += rowH;
        }
        keys = tableKeys;
        if (t.paging() != null && t.paging().pages() > 1 && t.id() != null) {
            at += m.gap() / 2;
            int page = t.paging().page(), pages = t.paging().pages();
            double bw = 0.1 * m.s(), lw = 0.3 * m.s(), start = x + (w - 2 * bw - lw - m.gap()) / 2;
            String prev = id(), nextId = id();
            add(new ScreenWidget(prev, ScreenWidget.Kind.BUTTON, start, y + at, bw, m.button(), "◀", on && page > 0));
            add(label(start + bw + m.gap() / 2, y + at, lw, m.button(), colored(texts.page(page + 1, pages), MUTED)));
            add(new ScreenWidget(nextId, ScreenWidget.Kind.BUTTON, start + bw + lw + m.gap(), y + at, bw, m.button(), "▶", on && page + 1 < pages));
            acts.put(prev, new Act.Action(t.id(), KIND_PAGE, Integer.toString(Math.max(0, page - 1)), null, null));
            acts.put(nextId, new Act.Action(t.id(), KIND_PAGE, Integer.toString(Math.min(pages - 1, page + 1)), null, null));
            at += m.button();
        }
        return at;
    }

    private double list(PanelNode.ListView l, double x, double y, double w, boolean on) {
        String key = l.id() == null ? "" : l.id();
        boolean selectable = l.select() == PanelNode.SelectMode.SINGLE && l.id() != null;
        String selected = view.chosen.getOrDefault(key, l.selected());
        double at = 0;
        if (l.items().isEmpty()) {
            Component empty = l.empty() == null || l.empty().isEmpty() ? Component.text("–") : DialogDowngrade.component(l.empty());
            add(label(x, y, w, m.text(), colored(empty, MUTED)).withAlign(ScreenWidget.Align.START));
            return m.text();
        }
        WidgetKeys listKeys = keys;
        for (PanelNode.ListView.Entry e : l.items()) {
            keys = new WidgetKeys(listKeys.path + "@" + e.key());
            boolean sub = e.subtitle() != null && !e.subtitle().isEmpty();
            double h = sub ? m.row() * 1.45 : m.row();
            boolean picked = e.key().equals(selected);
            String rowId = id();
            double iconSize = m.row() * 0.66, textX = x + 0.02 * m.s();
            Material mat = material(e.icon());
            if (mat != null) textX += iconSize + 0.015 * m.s();
            double rightW = e.right() == null || e.right().isEmpty() ? 0 : Math.min(w * 0.35, textW(e.right().plainText(), m.small()) + 0.03 * m.s());
            double badgeW = e.badge() == null || e.badge().isEmpty() ? 0 : Math.min(w * 0.25, textW(e.badge().plainText(), m.small()) + 0.03 * m.s());
            double titleW = Math.max(0.05, x + w - textX - rightW - badgeW - 0.02 * m.s());
            Component title = colored(DialogDowngrade.component(e.title()), picked ? GOLD : TEXT);
            if (selectable) {
                // the row is one button; its own text is the title, so hover keeps everything readable on the slate highlight
                add(new ScreenWidget(rowId, ScreenWidget.Kind.BUTTON, x, y + at, w, h - 0.006 * m.s(), "", on).withFill(picked ? 0xF0303A48 : RAISE).withHighlight(ROW_LIT));
                acts.put(rowId, new Act.Action(l.id(), KIND_SELECT, json(e.key()), null, null));
            } else {
                add(ScreenWidget.fill(rowId, x, y + at, w, h - 0.006 * m.s(), RAISE));
            }
            if (picked) add(ScreenWidget.fill(id(), x, y + at, 0.006 * m.s(), h - 0.006 * m.s(), 0xFF000000 | GOLD));
            if (!e.tooltip().isEmpty()) hints.put(rowId, tooltip(e.tooltip()));
            if (mat != null) add(ScreenWidget.icon(id(), x + 0.02 * m.s(), y + at + (h - iconSize) / 2 - 0.003 * m.s(), iconSize, iconSize, texts.listIcon(e.key(), mat)));
            double ty = sub ? y + at + 0.012 * m.s() : y + at + (h - m.text()) / 2 - 0.003 * m.s();
            add(label(textX, ty, titleW, m.text(), title).withAlign(ScreenWidget.Align.START));
            if (sub) add(label(textX, ty + m.text(), titleW, m.small(), colored(DialogDowngrade.component(e.subtitle()), MUTED)).withAlign(ScreenWidget.Align.START));
            if (badgeW > 0) add(label(x + w - rightW - badgeW - 0.01 * m.s(), y + at + (h - m.small()) / 2, badgeW, m.small(),
                    colored(DialogDowngrade.component(e.badge()), GOLD)).withFill(0xD0303A48));
            if (rightW > 0) add(label(x + w - rightW - 0.01 * m.s(), y + at + (h - m.small()) / 2, rightW, m.small(),
                    colored(DialogDowngrade.component(e.right()), MUTED)).withAlign(ScreenWidget.Align.END));
            at += h;
        }
        keys = listKeys;
        return at;
    }

    // ------------------------------------------------------------------ screen layout (0.74.0)

    static final double SWITCH_W = 0.07, SWITCH_H = 0.034, COMPACT_BUTTON = 0.055, COMPACT_VALUE = 0.1;
    static final int CODE_BOX = 0xF0141820, CARD_PANE = 0xC0252A33, ROW_PICKED = 0x60303A48, SWITCH_ON = 0xF05FB35F, SWITCH_OFF = 0xF03A4352;
    /** Panel blocks (0.74.0): group heading line height, outlined button fills, tinted chip fill; bold text is about 1/6 wider. */
    static final double GROUP_HEADING = 0.04, BOLD_WIDTH = 7.0 / 6;
    static final int OUTLINE_FILL = 0xE0161A21, OUTLINE_CHOSEN = 0xE02A2416, TINT_FILL = 0xE0161A21;

    /** A colour name of the panel blocks: theme names, {@code line} (the neutral frame) or {@code #RRGGBB}. */
    static int tokenColor(String name, int fallback) {
        if (name == null) return fallback;
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "danger", "error", "bad" -> BAD;
            case "warn" -> WARN;
            case "ok" -> OK;
            case "accent", "gold" -> GOLD;
            case "muted" -> MUTED;
            case "line", "neutral" -> LINE & 0xFFFFFF;
            default -> {
                if (name.matches("#[0-9a-fA-F]{6}")) yield Integer.parseInt(name.substring(1), 16);
                yield fallback;
            }
        };
    }

    /**
     * A box with a screen look: {@code row}/{@code row-selected} (list row, centred children, gold outline when
     * selected), {@code card} (raised pane with padding), {@code bar} (raised strip, centred children), and a column
     * with {@code scrollY} as an own scrolling region.
     */
    private double box(PanelNode.Box box, double x, double y, double w, String form) {
        String look = lookOf(box);
        boolean listRow = "row".equals(look) || "row-selected".equals(look), card = "card".equals(look), bar = "bar".equals(look);
        double padX = box.pad() * m.px(), padY = padX;
        if (listRow || bar) { padX = Math.max(padX, 0.014 * m.s()); padY = Math.max(padY, 0.008 * m.s()); }
        if (card) { padX = Math.max(padX, 0.02 * m.s()); padY = padX; }
        int backdrop = body.size();
        PanelNode.Button target = null;
        List<PanelNode> children = box.children();
        if (listRow) {   // a row-target button becomes the whole row's click area
            for (PanelNode c : children) if (c instanceof PanelNode.Button b && c.common().visible() && "row-target".equals(lookOf(c))) { target = b; break; }
            if (target != null) { PanelNode t = target; children = children.stream().filter(c -> c != t).toList(); }
        }
        double inner;
        if (box.scroll() == PanelNode.Box.Scroll.Y && box.maxHeight() > 0 && !box.horizontal())
            inner = region(box, x + padX, y + padY, w - 2 * padX, form);
        else if (box.horizontal())
            inner = row(children, x + padX, y + padY, w - 2 * padX, box.justify(), box.wrap(), box.gap(), form, listRow || bar);
        else
            inner = col(children, x + padX, y + padY, w - 2 * padX, box.gap(), form);
        double h = inner + 2 * padY;
        if (target != null) {
            String bid = id();
            body.add(backdrop, new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y, w, h, "", doc.effectivelyEnabled(target))
                    .withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT));
            acts.put(bid, switch (target.target()) {
                case PanelNode.Button.Act a -> new Act.Action(target.id(), KIND_CLICK, "", null, confirm(target.confirm()));
                case PanelNode.Button.Navigate nav -> new Act.Navigate(nav.panel(), nav.arg());
                case PanelNode.Button.Web web -> new Act.Web(web.link().module(), web.link().page());
            });
            hints.put(bid, target.common().tooltip().isEmpty() ? colored(DialogDowngrade.component(target.label()), TEXT) : tooltip(target.common().tooltip()));
        }
        if (card) body.add(backdrop, ScreenWidget.fill(id(), x, y, w, h, CARD_PANE));
        else if (bar) body.add(backdrop, ScreenWidget.fill(id(), x, y, w, h, RAISE_SOFT));
        Hint boxHint = hint(box);
        String frame = boxHint == null ? null : boxHint.field("frame");
        if (card && frame != null) outline(x, y, w, h, 0xFF000000 | tokenColor(frame, LINE & 0xFFFFFF));   // panel block: full frame
        if ("row-selected".equals(look)) {
            body.add(backdrop, ScreenWidget.fill(id(), x, y, w, h, ROW_PICKED));
            outline(x, y, w, h, 0xFF000000 | GOLD);
        }
        return h;
    }

    private void outline(double x, double y, double w, double h, int argb) {
        double t = 0.003 * m.s();
        add(ScreenWidget.fill(id(), x, y, w, t, argb));
        add(ScreenWidget.fill(id(), x, y + h - t, w, t, argb));
        add(ScreenWidget.fill(id(), x, y, t, h, argb));
        add(ScreenWidget.fill(id(), x + w - t, y, t, h, argb));
    }

    /**
     * A column with {@code scrollY}: at most {@code maxHeight} high, children that do not fit completely are left out,
     * the offset lives in {@link View#regions} (the wheel moves it while the pointer is on the region), and a row that
     * just became selected is scrolled into view.
     */
    private double region(PanelNode.Box box, double x, double y, double w, String form) {
        String key = box.common().id() != null ? box.common().id() : "r#" + regionsSeen;
        regionsSeen++;
        double gap = box.gap() > 0 ? box.gap() * m.px() : m.gap();
        double maxH = box.maxHeight() * m.px();
        int start = body.size();
        List<double[]> kids = new ArrayList<>();   // {first widget, end widget, top, height}
        double at = 0, selTop = 0, selH = 0;
        boolean first = true;
        String selected = null;
        for (PanelNode c : box.children()) {
            if (!c.common().visible()) continue;
            double top = at + (first ? 0 : gap);
            int from = body.size();
            double h = node(c, x, y + top, w, form);
            if (h <= 0) continue;
            kids.add(new double[] { from, body.size(), top, h });
            if ("row-selected".equals(lookOf(c))) { selected = c.common().id() == null ? "#" + kids.size() : c.common().id(); selTop = top; selH = h; }
            at = top + h;
            first = false;
        }
        double visible = Math.min(at, maxH), max = Math.max(0, at - visible);
        double off = view.regions.getOrDefault(key, 0.0);
        if (selected != null && !selected.equals(view.regionSelected.get(key))) {
            if (selTop < off) off = selTop;
            else if (selTop + selH > off + visible) off = selTop + selH - visible;
        }
        if (selected != null) view.regionSelected.put(key, selected);
        off = Math.max(0, Math.min(max, off));
        for (double[] k : kids) if (k[2] >= off - 1e-6) { off = Math.min(max, k[2]); break; }   // start at a whole row: no empty band at the top
        view.regions.put(key, off);
        List<ScreenWidget> kept = new ArrayList<>();
        for (double[] k : kids) {
            if (k[2] - off < -1e-6 || k[2] + k[3] - off > visible + 1e-6) continue;
            for (int i = (int) k[0]; i < (int) k[1]; i++) { ScreenWidget wd = body.get(i); kept.add(moved(wd, wd.u(), wd.v() - off)); }
        }
        body.subList(start, body.size()).clear();
        body.addAll(kept);
        if (max > 0) {   // own thin scroll bar at the right edge of the region
            double track = visible, thumb = Math.max(0.03 * m.s(), track * visible / at), bar = 0.006 * m.s();
            add(ScreenWidget.fill(id(), x + w - bar, y, bar, track, 0x60343B47));
            add(ScreenWidget.fill(id(), x + w - bar, y + (track - thumb) * (off / max), bar, thumb, 0xD0E3B04B));
        }
        for (int i = start; i < body.size(); i++) regionOf.put(body.get(i).id(), key);
        regionMax.put(key, max);
        return visible;
    }

    /** A toggle drawn as a switch at the right end of its space; the whole space is the click target. */
    private double switchToggle(PanelNode.Toggle t, double x, double y, double w, boolean on, String form) {
        boolean value = form != null && view.form.get(t.id()) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : t.value();
        double h = m.button(), tw = SWITCH_W * m.s(), th = SWITCH_H * m.s(), inset = 0.004 * m.s();
        String bid = id();
        add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y, w, h, "", on).withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT));
        String text = t.label().plainText();
        if (!text.isBlank()) add(label(x, y, Math.max(0.03, w - tw - 0.02 * m.s()), h, colored(DialogDowngrade.component(t.label()), TEXT))
                .withAlign(ScreenWidget.Align.START).withTextHeight(m.text()));
        double tx = x + w - tw, ty = y + (h - th) / 2, knob = th - 2 * inset;
        add(ScreenWidget.fill(id(), tx, ty, tw, th, !on ? 0x80404040 : value ? SWITCH_ON : SWITCH_OFF));
        add(ScreenWidget.fill(id(), value ? tx + tw - knob - inset : tx + inset, ty + inset, knob, knob, 0xFFE8E8E8));
        acts.put(bid, form != null ? new Act.FormSet(t.id(), new JsonPrimitive(!value), null) : new Act.Action(t.id(), KIND_CHANGE, Boolean.toString(!value), null, null));
        Component tip = !t.common().tooltip().isEmpty() ? tooltip(t.common().tooltip())
                : t.description() != null && !t.description().isEmpty() ? colored(DialogDowngrade.component(t.description()), MUTED) : null;
        if (tip != null) hints.put(bid, tip);
        return h;
    }

    /** "−  value  +" at the right end of its space, without a label column. */
    private double compactNumber(PanelNode.NumberField f, double x, double y, double w, boolean on, String form) {
        double v = form != null && view.form.get(f.id()) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : f.value();
        double bw = COMPACT_BUTTON * m.s(), vw = COMPACT_VALUE * m.s(), h = m.button();
        double bx = x + Math.max(0, w - 2 * bw - vw);
        double s = f.step() > 0 ? f.step() : 1;
        double down = clamp(v - s, f.min(), f.max()), up = clamp(v + s, f.min(), f.max());
        double bigDown = clamp(v - 10 * s, f.min(), f.max()), bigUp = clamp(v + 10 * s, f.min(), f.max());
        String minus = id(), plus = id();
        add(new ScreenWidget(minus, ScreenWidget.Kind.BUTTON, bx, y, bw, h, "−", on && v > f.min()).withTextHeight(m.text()));
        add(label(bx + bw, y, vw, h, Component.text(fmt(v, f.decimals())).color(TextColor.color(TEXT))).withFill(0xD0141820).withTextHeight(m.text()));
        add(new ScreenWidget(plus, ScreenWidget.Kind.BUTTON, bx + bw + vw, y, bw, h, "+", on && v < f.max()).withTextHeight(m.text()));
        if (form != null) {
            acts.put(minus, new Act.FormSet(f.id(), new JsonPrimitive(down), new JsonPrimitive(bigDown)));
            acts.put(plus, new Act.FormSet(f.id(), new JsonPrimitive(up), new JsonPrimitive(bigUp)));
        } else {
            acts.put(minus, new Act.Action(f.id(), KIND_CHANGE, num(down), num(bigDown), null));
            acts.put(plus, new Act.Action(f.id(), KIND_CHANGE, num(up), num(bigUp), null));
        }
        if (!f.common().tooltip().isEmpty()) { hints.put(minus, tooltip(f.common().tooltip())); hints.put(plus, tooltip(f.common().tooltip())); }
        return h;
    }

    /** Every option as a chip of its own width, wrapping to more lines; the chosen one gold. */
    private double chips(PanelNode.Select s, double x, double y, double w, boolean on, String form) {
        if (s.options().isEmpty()) return 0;
        String value = form != null && view.form.get(s.id()) instanceof JsonPrimitive p && p.isString() ? p.getAsString()
                : s.value() != null ? s.value() : s.options().getFirst().id();
        double at = 0, h = m.button(), gap = m.gap() / 2;
        if (!s.label().plainText().isBlank() && "chips-inline".equals(lookOf(s))) {   // panel block: the label left of the chips
            double lw = Math.min(w * 0.35, textW(s.label().plainText(), m.text()) + 0.03 * m.s());
            add(label(x, y, lw, h, colored(DialogDowngrade.component(s.label()), MUTED)).withAlign(ScreenWidget.Align.START).withTextHeight(m.text()));
            x += lw;
            w -= lw;
        } else if (!s.label().isEmpty()) {
            add(label(x, y, w, m.small(), colored(DialogDowngrade.component(s.label()), MUTED)).withAlign(ScreenWidget.Align.START));
            at += m.small() + 0.004 * m.s();
        }
        double cx = x, cy = y + at;
        for (PanelNode.Select.Option o : s.options()) {
            Component label = DialogDowngrade.component(o.label());
            double ow = Math.min(w, textW(plain(label), m.small()) + 0.05 * m.s());
            if (cx > x && cx + ow > x + w + 1e-9) { cx = x; cy += h + gap; }
            String bid = id();
            add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, cx, cy, ow, h, label, on).withTextHeight(m.small()).withSelected(o.id().equals(value)));
            acts.put(bid, form != null ? new Act.FormSet(s.id(), new JsonPrimitive(o.id()), null) : new Act.Action(s.id(), KIND_CHANGE, json(o.id()), null, null));
            if (!o.tooltip().isEmpty()) hints.put(bid, tooltip(o.tooltip()));
            cx += ow + gap;
        }
        return cy + h - y;
    }

    // ------------------------------------------------------------------ inputs

    private double badgeWidth(PanelNode.Badge b) {
        return ScreenRuntime.naturalLabelWidth(DialogDowngrade.component(b.text()), m.small(), m.pixelStep()) + 0.03 * m.s();
    }

    private Component buttonLabel(PanelNode.Button b) {
        return DialogDowngrade.component(b.label().isEmpty() ? UiText.plain(b.id() == null ? "?" : b.id()) : b.label());
    }

    private double buttonWidth(PanelNode.Button b) {
        double icon = material(b.icon()) != null ? m.button() * 0.7 + 0.01 * m.s() : 0;
        return Math.max(0.12 * m.s(), ScreenRuntime.naturalLabelWidth(buttonLabel(b), m.small(), m.pixelStep()) + 0.05 * m.s() + icon);
    }

    private double button(PanelNode.Button b, double x, double y, double w, boolean on) {
        String bid = id();
        double bw = w;   // the parent row (intrinsic width, see pref) or column decides
        Material mat = material(b.icon());
        Component label = buttonLabel(b);
        ScreenWidget widget = new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y, bw, m.button(), mat == null ? label : Component.empty(), on)
                .withTextHeight(m.small());
        widget = switch (b.style()) {
            case PRIMARY -> widget.withFill(0xF0E3B04B).withHighlight(0xF0F2C66A).withText(mat == null ? label.colorIfAbsent(TextColor.color(INK)) : Component.empty());
            // 0.89.0 (calmer look): a dark red tint at rest, the full red only under the pointer
            case DANGER -> widget.withFill(0xE0472A2E).withHighlight(0xF0A33B3B);
            case GHOST -> widget.withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT);
            default -> mat == null ? widget : widget.withHighlight(ROW_LIT);
        };
        Hint bh = hint(b);
        boolean outlined = bh != null && "outlined".equals(bh.look()), chosen = bh != null && bh.flag("chosen");
        if (outlined) {   // panel block: dark fill, frame and text in the style's colour (gold when chosen)
            int edge = chosen ? GOLD : b.style() == PanelNode.Button.Style.DANGER ? BAD : b.style() == PanelNode.Button.Style.PRIMARY ? GOLD : LINE & 0xFFFFFF;
            int ink = chosen ? GOLD : b.style() == PanelNode.Button.Style.DANGER ? BAD : b.style() == PanelNode.Button.Style.PRIMARY ? GOLD : TEXT;
            widget = widget.withFill(chosen ? OUTLINE_CHOSEN : OUTLINE_FILL).withHighlight(ROW_LIT)
                    .withText(mat == null ? label.color(TextColor.color(ink)) : Component.empty());
            add(widget);
            outline(x, y, bw, m.button(), 0xFF000000 | edge);
        } else {
            if (chosen) widget = widget.withSelected(true);   // panel block: the chosen one of a group, gold like a chip
            add(widget);
        }
        if (mat != null) {
            double size = Math.min(bw, m.button() * 0.7);
            double gap = 0.01 * m.s();
            double room = bw - size - 3 * gap; // one gap between icon and text and two outer insets
            double tw = Math.clamp(ScreenRuntime.naturalLabelWidth(label, m.small(), m.pixelStep()), 0, Math.max(0, room));
            double start = x + (bw - size - (tw > 0 ? gap + tw : 0)) / 2;
            add(ScreenWidget.icon(id(), start, y + (m.button() - size) / 2, size, size, mat));
            if (tw > 0) add(ScreenWidget.label(id(), start + size + gap, y + (m.button() - m.small()) / 2 - 0.002 * m.s(), tw, m.small(),
                    b.style() == PanelNode.Button.Style.PRIMARY ? label.colorIfAbsent(TextColor.color(INK)) : label));
        }
        Act act = switch (b.target()) {
            case PanelNode.Button.Act a -> new Act.Action(b.id(), KIND_CLICK, "", null, confirm(b.confirm()));
            case PanelNode.Button.Navigate nav -> new Act.Navigate(nav.panel(), nav.arg());
            case PanelNode.Button.Web web -> new Act.Web(web.link().module(), web.link().page());
        };
        acts.put(bid, act);
        if (!b.common().tooltip().isEmpty()) hints.put(bid, tooltip(b.common().tooltip()));
        return m.button();
    }

    private double toggle(PanelNode.Toggle t, double x, double y, double w, boolean on, String form) {
        boolean value = form != null && view.form.get(t.id()) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : t.value();
        String bid = id();
        Component label = Component.text(value ? "■ " : "□ ").color(TextColor.color(value ? GOLD : MUTED)).append(colored(DialogDowngrade.component(t.label()), TEXT));
        add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y, w, m.button(), label, on).withTextHeight(m.text())
                .withAlign(ScreenWidget.Align.START).withFill(ScreenWidget.FILL_NONE).withHighlight(ROW_LIT));
        acts.put(bid, form != null ? new Act.FormSet(t.id(), new JsonPrimitive(!value), null) : new Act.Action(t.id(), KIND_CHANGE, Boolean.toString(!value), null, null));
        if (!t.common().tooltip().isEmpty()) hints.put(bid, tooltip(t.common().tooltip()));
        double at = m.button();
        if (t.description() != null && !t.description().isEmpty()) {
            for (Component part : wrap(t.description(), w - 0.04 * m.s(), m.small())) {
                add(label(x + 0.04 * m.s(), y + at, w - 0.04 * m.s(), m.small(), colored(part, MUTED)).withAlign(ScreenWidget.Align.START));
                at += m.small();
            }
        }
        return at;
    }

    private double number(String elementId, UiText label, double min, double max, double step, double value, String format, int decimals,
                          double x, double y, double w, boolean on, String form) {
        double v = form != null && view.form.get(elementId) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : value;
        double bw = 0.08 * m.s(), valueW = Math.min(0.32 * m.s(), w * 0.3), labelW = Math.max(0.05, w - 2 * bw - valueW - m.gap());
        add(label(x, y, labelW, m.button(), colored(DialogDowngrade.component(label), TEXT)).withAlign(ScreenWidget.Align.START).withTextHeight(m.text()));
        double bx = x + labelW + m.gap();
        String minus = id(), plus = id();
        double s = step > 0 ? step : 1;
        double down = clamp(v - s, min, max), up = clamp(v + s, min, max), bigDown = clamp(v - 10 * s, min, max), bigUp = clamp(v + 10 * s, min, max);
        add(new ScreenWidget(minus, ScreenWidget.Kind.BUTTON, bx, y, bw, m.button(), "−", on && v > min));
        String shown = format != null && format.contains("{v}") ? format.replace("{v}", fmt(v, decimals)) : fmt(v, decimals);
        add(label(bx + bw, y, valueW, m.button(), Component.text(shown).color(TextColor.color(GOLD))).withTextHeight(m.text()));
        add(new ScreenWidget(plus, ScreenWidget.Kind.BUTTON, bx + bw + valueW, y, bw, m.button(), "+", on && v < max));
        if (form != null) {
            acts.put(minus, new Act.FormSet(elementId, new JsonPrimitive(down), new JsonPrimitive(bigDown)));
            acts.put(plus, new Act.FormSet(elementId, new JsonPrimitive(up), new JsonPrimitive(bigUp)));
        } else {
            acts.put(minus, new Act.Action(elementId, KIND_CHANGE, num(down), num(bigDown), null));
            acts.put(plus, new Act.Action(elementId, KIND_CHANGE, num(up), num(bigUp), null));
        }
        return m.button();
    }

    private double select(PanelNode.Select s, double x, double y, double w, boolean on, String form) {
        if (s.options().isEmpty()) return 0;
        String value = form != null && view.form.get(s.id()) instanceof JsonPrimitive p && p.isString() ? p.getAsString()
                : s.value() != null ? s.value() : s.options().getFirst().id();
        double at = 0;
        if (!s.label().isEmpty()) {
            add(label(x, y, w, m.small(), colored(DialogDowngrade.component(s.label()), MUTED)).withAlign(ScreenWidget.Align.START));
            at += m.small() + 0.004 * m.s();
        }
        int current = 0;
        for (int i = 0; i < s.options().size(); i++) if (s.options().get(i).id().equals(value)) current = i;
        if (s.style() == PanelNode.Select.Style.SEGMENTED && s.options().size() <= 8) {
            double ow = (w - m.gap() / 2 * (s.options().size() - 1)) / s.options().size();
            for (int i = 0; i < s.options().size(); i++) {
                PanelNode.Select.Option o = s.options().get(i);
                String bid = id();
                add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x + i * (ow + m.gap() / 2), y + at, ow, m.button(), DialogDowngrade.component(o.label()), on)
                        .withTextHeight(m.small()).withSelected(i == current));
                acts.put(bid, form != null ? new Act.FormSet(s.id(), new JsonPrimitive(o.id()), null) : new Act.Action(s.id(), KIND_CHANGE, json(o.id()), null, null));
                if (!o.tooltip().isEmpty()) hints.put(bid, tooltip(o.tooltip()));
            }
        } else {
            String bid = id();
            String nextId = s.options().get((current + 1) % s.options().size()).id();
            String prevId = s.options().get((current - 1 + s.options().size()) % s.options().size()).id();
            Component shown = DialogDowngrade.component(s.options().get(current).label()).append(Component.text("  ◀ ▶").color(TextColor.color(GOLD)));
            add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x, y + at, w, m.button(), shown, on).withTextHeight(m.text()).withAlign(ScreenWidget.Align.START).withHighlight(ROW_LIT));
            acts.put(bid, form != null ? new Act.FormSet(s.id(), new JsonPrimitive(nextId), new JsonPrimitive(prevId))
                    : new Act.Action(s.id(), KIND_CHANGE, json(nextId), json(prevId), null));
            hints.put(bid, tooltipOr(s.common().tooltip(), "◀ ▶"));
        }
        return at + m.button();
    }

    private double input(PanelNode.Input i, double x, double y, double w, boolean on, String form) {
        String value = form != null && view.form.get(i.id()) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : i.value() == null ? "" : i.value();
        double at = 0;
        if (!i.label().isEmpty() && "inline".equals(lookOf(i))) {   // panel block: the label left of the field on one row
            double lw = Math.min(w * 0.35, textW(i.label().plainText(), m.text()) + 0.03 * m.s());
            add(label(x, y, lw, m.button(), colored(DialogDowngrade.component(i.label()), MUTED)).withAlign(ScreenWidget.Align.START).withTextHeight(m.text()));
            x += lw;
            w -= lw;
        } else if (!i.label().isEmpty()) {
            add(label(x, y, w, m.small(), colored(DialogDowngrade.component(i.label()), MUTED)).withAlign(ScreenWidget.Align.START));
            at += m.small() + 0.004 * m.s();
        }
        String bid = id();
        Component shown = value.isEmpty()
                ? colored(i.placeholder() == null || i.placeholder().isEmpty() ? Component.text("…") : DialogDowngrade.component(i.placeholder()), MUTED)
                : Component.text(value).color(TextColor.color(TEXT));
        if (i.search()) shown = Component.text("⌕ ").color(TextColor.color(GOLD)).append(shown);
        add(new ScreenWidget(bid, ScreenWidget.Kind.INPUT, x, y + at, w, m.button(), shown, on).withTextHeight(m.text()).withAlign(ScreenWidget.Align.START).withHighlight(ROW_LIT));
        acts.put(bid, new Act.Edit(i.id(), i.label(), value, i.maxLength() > 0 ? i.maxLength() : 256, form, i.search(), false));
        if (!i.common().tooltip().isEmpty()) hints.put(bid, tooltip(i.common().tooltip()));
        return at + m.button();
    }

    private double form(PanelNode.Form f, double x, double y, double w, boolean on) {
        double at = col(f.children(), x, y, w, 0, f.id());
        at += m.gap();
        String bid = id();
        Component label = DialogDowngrade.component(f.submit().isEmpty() ? UiText.plain("OK") : f.submit()).colorIfAbsent(TextColor.color(INK));
        double bw = Math.min(w, textW(plain(label), m.small()) + 0.08 * m.s());
        add(new ScreenWidget(bid, ScreenWidget.Kind.BUTTON, x + w - bw, y + at, bw, m.button(), label, on)
                .withTextHeight(m.small()).withFill(0xF0E3B04B).withHighlight(0xF0F2C66A));
        acts.put(bid, new Act.Submit(f.id(), formValues(f), confirm(f.confirm())));
        return at + m.button();
    }

    /** Values of all fields of a form: the player's edits in the view, else the values the server sent. */
    JsonObject formValues(PanelNode.Form f) {
        JsonObject out = new JsonObject();
        collect(f.children(), out);
        return out;
    }

    private void collect(List<PanelNode> nodes, JsonObject out) {
        for (PanelNode n : nodes) {
            if (n instanceof PanelNode.Form) continue;
            String id = n.id();
            JsonElement edited = id == null ? null : view.form.get(id);
            switch (n) {
                case PanelNode.Toggle t -> out.add(id, edited != null ? edited : new JsonPrimitive(t.value()));
                case PanelNode.Slider s -> out.add(id, edited != null ? edited : new JsonPrimitive(s.value()));
                case PanelNode.NumberField s -> out.add(id, edited != null ? edited : new JsonPrimitive(s.value()));
                case PanelNode.Select s -> {
                    String v = s.value() != null ? s.value() : s.options().isEmpty() ? null : s.options().getFirst().id();
                    if (edited != null) out.add(id, edited); else if (v != null) out.add(id, new JsonPrimitive(v));
                }
                case PanelNode.Input i -> out.add(id, edited != null ? edited : new JsonPrimitive(i.value() == null ? "" : i.value()));
                default -> collect(n.nested(), out);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private String id() { return keys.path + "#" + keys.part++; }

    private static boolean empty(UiText t) { return t == null || t.isEmpty(); }

    private void add(ScreenWidget w) { body.add(w); }

    private ScreenWidget label(double x, double y, double w, double h, Component text) {
        return ScreenWidget.label(id(), x, y, Math.max(0.01, w), h, text);
    }

    /** Width of {@code text} in panel units at line height {@code h}, at the size the runtime really draws it (pixel step and floor). */
    double textW(String text, double h) {
        return ScreenRuntime.naturalTextWidth(text, h, m.pixelStep());
    }

    /** Word wrap of one line to width {@code w}; keeps the first segment's colour for every part. */
    List<Component> wrap(UiText line, double w, double h) {
        String plain = line.plainText();
        if (textW(plain, h) <= w || plain.isBlank()) return List.of(DialogDowngrade.component(line));
        Integer color = line.segments().isEmpty() ? null : line.segments().getFirst().color();
        List<Component> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : plain.split(" ")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (textW(candidate, h) > w && !current.isEmpty()) {
                out.add(seg(current.toString(), color));
                current = new StringBuilder(word);
            } else {
                current = new StringBuilder(candidate);
            }
        }
        if (!current.isEmpty()) out.add(seg(current.toString(), color));
        return out;
    }

    private static Component seg(String text, Integer color) {
        Component c = Component.text(text);
        return color == null ? c : c.color(TextColor.color(color & 0xFFFFFF));
    }

    static Component colored(Component c, int rgb) { return c.colorIfAbsent(TextColor.color(rgb)); }

    static String plain(Component c) { return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c); }

    private static Component tooltip(List<UiText> lines) {
        StringBuilder sb = new StringBuilder();
        for (UiText l : lines) sb.append(sb.isEmpty() ? "" : " · ").append(l.plainText());
        return Component.text(sb.toString()).color(TextColor.color(MUTED));
    }

    private static Component tooltipOr(List<UiText> lines, String fallback) {
        return lines.isEmpty() ? Component.text(fallback).color(TextColor.color(MUTED)) : tooltip(lines);
    }

    static ScreenWidget.Align align(PanelNode.Align a) {
        if (a == null) return ScreenWidget.Align.START;
        return switch (a) { case END -> ScreenWidget.Align.END; case CENTER -> ScreenWidget.Align.CENTER; default -> ScreenWidget.Align.START; };
    }

    static int color(PanelColor c, int fallback) {
        if (c == null) return fallback;
        if (c.token() == null) return c.argb() & 0xFFFFFF;
        return switch (c.token()) {
            case ACCENT -> GOLD;
            case OK -> OK;
            case WARN -> WARN;
            case DANGER -> BAD;
            case MUTED -> MUTED;
            case RARITY_COMMON -> 0xFFFFFF;
            case RARITY_UNCOMMON -> 0x55FF55;
            case RARITY_RARE -> 0x55FFFF;
            case RARITY_EPIC -> 0xFF55FF;
            case RARITY_LEGENDARY -> 0xFFAA00;
            case RARITY_MYTHIC -> 0xFF5555;
        };
    }

    static Material material(PanelIcon icon) {
        if (icon == null || icon.base() == null) return null;
        Icon base = icon.base();
        if (base.kind() == Icon.Kind.ITEM) return matchItem(base.id());
        if (base.kind() == Icon.Kind.SPRITE) return spriteMaterial(base.id());
        return null;
    }

    /**
     * The item with an own {@code item_model} (a plugin's imported model or texture), or the plain material when the
     * server cannot set item models (before 1.21.4) or the key is invalid.
     */
    static Object modelled(Material material, String model) {
        org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(model.toLowerCase(Locale.ROOT));
        if (key == null || !material.isItem()) return material;
        try {
            org.bukkit.inventory.ItemStack stack = new org.bukkit.inventory.ItemStack(material);
            org.bukkit.inventory.meta.ItemMeta meta = stack.getItemMeta();
            if (meta == null) return material;
            org.bukkit.inventory.meta.ItemMeta.class.getMethod("setItemModel", org.bukkit.NamespacedKey.class).invoke(meta, key);
            stack.setItemMeta(meta);
            return stack;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError older) { return material; }
    }

    /** {@code minecraft:item/diamond} or {@code item/diamond} → DIAMOND; other sprites have no item. */
    static Material spriteMaterial(String sprite) {
        if (sprite == null) return null;
        String path = sprite.contains(":") ? sprite.substring(sprite.indexOf(':') + 1) : sprite;
        if (path.startsWith("item/")) return matchItem(path.substring(5));
        if (path.startsWith("block/")) return matchItem(path.substring(6));
        return null;
    }

    private static Material matchItem(String id) {
        if (id == null) return null;
        Material m = Material.matchMaterial(id);
        return m == null || m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR ? null : m;
    }

    static DialogDowngrade.Confirm confirm(PanelNode.Button.Confirm c) {
        return c == null ? null : new DialogDowngrade.Confirm(c.title(), c.text(), c.yes(), c.no());
    }

    private static double clamp(double v, double min, double max) { return Math.max(min, Math.min(max, v)); }

    private static String json(String s) { return new JsonPrimitive(s).toString(); }

    private static String num(double v) { return new JsonPrimitive(v == Math.rint(v) ? (Number) (long) v : (Number) v).toString(); }

    private static String sortJson(String column, boolean desc) {
        JsonObject o = new JsonObject();
        o.addProperty("column", column);
        o.addProperty("dir", desc ? "desc" : "asc");
        return o.toString();
    }

    static String fmt(double v) { return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v); }

    static String fmt(double v, int decimals) {
        if (decimals <= 0) return v == Math.rint(v) ? Long.toString((long) v) : fmt(v);
        return String.format(Locale.ROOT, "%." + Math.min(6, decimals) + "f", v);
    }

    static String clock(long ms, PanelNode.Timer.Format format) {
        long sec = Math.max(0, ms / 1000);
        return switch (format == null ? PanelNode.Timer.Format.MM_SS : format) {
            case HH_MM_SS -> String.format(Locale.ROOT, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60);
            case RELATIVE -> sec >= 3600 ? (sec / 3600) + " h" : sec >= 60 ? (sec / 60) + " min" : sec + " s";
            default -> String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60);
        };
    }
}
