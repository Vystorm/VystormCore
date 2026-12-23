package Vystorm.vystorm_core.screen.html.internal;

import Vystorm.vystorm_core.screen.HtmlAction;
import Vystorm.vystorm_core.screen.HtmlScreen;
import Vystorm.vystorm_core.screen.HtmlScreenHandle;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One player's open HTML screen: a {@link ScreenSpec} with a single MAP widget and the page drawn on it.
 *
 * <p>Threads: every field is owned by the player's thread (handle calls from other threads are handed over). Each
 * change starts at most one background job per session: it builds the document, renders it when needed, cuts the
 * visible window, draws the scroll strip and encodes the map bytes; the player's thread only applies the bytes. Changes
 * that arrive while a job runs are merged into one follow-up job with the latest state.
 */
public final class HtmlSession implements HtmlScreenHandle {
    /** Everything the session needs from the server; production: {@code HtmlScreens}, tests: a fake. */
    public interface Platform {
        ScreenOpenResult open(ScreenSpec spec);
        Optional<ScreenSession> session();
        /** Runs {@code work} off the server and region threads. */
        void async(Runnable work);
        /** Runs {@code work} on the player's thread. */
        void onPlayer(Runnable work);
        /** Runs {@code work} on the player's thread after {@code ticks} server ticks. */
        default void later(long ticks, Runnable work) { onPlayer(work); }
        /** Asks the player for one line of text, prefilled with {@code initial}. */
        void prompt(String title, String initial, Consumer<String> submit);
        /** The viewer's text for a {@code {lang:namespace:key}} reference (unchanged when unknown). */
        String resolve(String ref);
        /** Whether the player sees technical errors (admins) instead of the fallback. */
        boolean admin();
        /** The plugin's own fallback for this player. Only called when the plugin set one. */
        void fallback();
        HtmlAssets assets();
        /** The encoder for the configured colour mode and this player's client (asked once, at open). */
        TileEncoder encoder();
        /** Whether this client can draw the map canvas at all (false: the plain layout right away). */
        default boolean canvasPossible() { return true; }
        /** Wall clock in milliseconds (hover throttling). */
        default long now() { return System.currentTimeMillis(); }
        /** The admin's text for a failed render (language file key {@code screen.html-error}). */
        default Object errorText(String screenId, String reason) { return "HTML screen '" + screenId + "': " + reason; }
        /**
         * Core's own fallback when the plugin set none: a dialog with the page's text, its fields and one button per
         * link or button. {@code clicked} gets the button label and the entered values by field key.
         */
        default void dialog(String title, String text, List<DialogField> fields, List<String> buttons,
                            BiConsumer<String, Map<String, String>> clicked) { }
    }

    /** A field of Core's fallback dialog: {@code toggle} = a checkbox (initial "true"/"false"). */
    public record DialogField(String key, String label, String initial, boolean toggle) { }

    /** Hover redraws per viewer are at least this far apart (at most 4 per second). */
    static final long HOVER_INTERVAL_MS = 250;
    /** How often the first frame waits for Core to spawn the map frames (2 ticks apart) before giving up. */
    static final int FRAME_WAITS = 20;
    /** Id of the one MAP widget. */
    public static final String MAP_ID = "html";
    /** Panel size the canvas is fitted into (panel units, like Core's other screens). */
    static final double MAX_WIDTH = 1.25, MAX_HEIGHT = 1.0;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(lang:[^:{}\\s]+:[A-Za-z0-9_.\\-]+|[A-Za-z0-9_.\\-]+)}");
    private static final Set<String> BUTTON_TYPES = Set.of("submit", "button", "reset", "image");

    private final Player player;
    private final HtmlScreen screen;
    private final HtmlRenderer renderer;
    private final Platform platform;
    private final Map<String, Object> values;
    /** What the player entered, by element id: field text, chosen option, "true"/"false" for boxes. */
    private final Map<String, String> fields = new LinkedHashMap<>();
    private String html;
    private volatile boolean closed;
    private ScreenSpec spec;
    private TileEncoder encoder;
    private HtmlFrame frame;
    private HtmlViewport viewport;
    /** Long pages are laid out narrower, beside the scroll strip. */
    private boolean narrow;
    private String hovered, focused, pendingHover;
    private long lastHoverRender = Long.MIN_VALUE / 2;
    private boolean busy, wantRender, wantDraw, errorShown;
    /** The client cannot draw the canvas: the screen shows {@link HtmlFallbackLayout} pages instead. */
    private boolean fallback;
    private int fallbackPage;

    public HtmlSession(Player player, HtmlScreen screen, HtmlRenderer renderer, Platform platform) {
        this.player = player;
        this.screen = screen;
        this.renderer = renderer;
        this.platform = platform;
        this.values = new LinkedHashMap<>(screen.values());
        this.html = screen.html();
    }

    /** Opens the screen and starts the first render. Player's thread. */
    public ScreenOpenResult open() {
        encoder = platform.encoder();
        ScreenWidget.MapGrid grid = screen.grid();
        // The widget has the window's proportions: the shader stretches each tile's image rows over the whole tile
        // and draws packed pixels two map pixels wide, so the page keeps square pixels in every colour mode.
        int[] window = encoder.windowSize(grid);
        double scale = Math.min(MAX_WIDTH / window[0], MAX_HEIGHT / window[1]);
        double w = window[0] * scale, h = window[1] * scale;
        ScreenWidget map = ScreenWidget.map(MAP_ID, 0, 0, w, h, grid, Component.text(screen.id()));
        spec = ScreenSpec.builder(screen.id(), new ScreenLayout(w, h, List.of(map)))
                .onInput(this::input)
                .fallback(p -> fallbackOrDialog())
                .build();
        ScreenOpenResult result = platform.open(spec);
        if (!result.opened()) return result;
        ScreenSession session = platform.session().orElse(null);
        // Only PINNED screens on clients that draw maps can show the canvas. Core spawns the map frames a moment after
        // open, so whether the canvas really shows is checked again when the first frame is applied.
        if (session != null && (session.mode() != ScreenSpec.Mode.PINNED || !platform.canvasPossible())) {
            fallback = true;
            showFallback(session);
            return result;
        }
        if (session != null) session.trackPointer(MAP_ID, true);
        request(true);
        return result;
    }

    public ScreenSpec spec() { return spec; }

    /** The scroll position (null before the first frame). */
    public HtmlViewport viewport() { return viewport; }

    /** Width the page is laid out at. */
    public int pageWidth() {
        int full = screen.grid().columns() * encoder().pixelsPerTileWidth();
        return narrow ? full - HtmlViewport.STRIP : full;
    }

    private TileEncoder encoder() { return encoder != null ? encoder : (encoder = platform.encoder()); }

    /** Interactive elements of the frame on screen (empty before the first frame). */
    public List<HtmlHit> hits() { HtmlFrame f = frame; return f == null ? List.of() : f.hits(); }

    // ------------------------------------------------------------------ document

    /** What a document is built from; taken on the player's thread, turned into HTML in the background. */
    record Inputs(String html, Map<String, String> values, Map<String, String> langs, Map<String, String> fields,
                  String hovered, String focused) { }

    private Inputs inputs() {
        Map<String, String> plainValues = new LinkedHashMap<>();
        values.forEach((k, v) -> plainValues.put(k, plain(v)));
        Map<String, String> langs = new LinkedHashMap<>();
        Matcher m = PLACEHOLDER.matcher(html);
        while (m.find()) if (m.group(1).startsWith("lang:")) langs.computeIfAbsent(m.group(1), k -> stripLegacy(platform.resolve("{" + k + "}")));
        return new Inputs(html, plainValues, langs, new LinkedHashMap<>(fields), hovered, focused);
    }

    /** The document as this viewer gets it: placeholders and language references filled in, fields as entered. */
    public String documentForViewer() { return document(inputs()); }

    /** Pure: the document for {@code in}. Any thread. */
    static String document(Inputs in) {
        Matcher m = PLACEHOLDER.matcher(in.html());
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            String text;
            if (key.startsWith("lang:")) text = escape(in.langs().getOrDefault(key, m.group()));
            else if (in.values().containsKey(key)) text = escape(in.values().get(key));
            else text = m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(text));
        }
        m.appendTail(out);
        Document doc = Jsoup.parse(out.toString());
        doc.outputSettings().prettyPrint(false);
        for (Element style : doc.select("style")) style.text(states(style.data()));
        int[] counter = { 0 };
        for (Element element : doc.getAllElements()) {
            if (!interactive(element)) continue;
            counter[0]++;
            String id = element.id().isEmpty() ? "el-" + counter[0] : element.id();
            if (id.equals(in.hovered())) element.addClass("vystorm-hover");
            if (id.equals(in.focused())) element.addClass("vystorm-focus");
            String typed = in.fields().get(id);
            if (typed == null) continue;
            String type = element.attr("type").toLowerCase(java.util.Locale.ROOT);
            if (element.tagName().equals("input") && (type.equals("checkbox") || type.equals("radio"))) {
                if (Boolean.parseBoolean(typed)) element.attr("checked", "checked"); else element.removeAttr("checked");
                continue;
            }
            switch (element.tagName()) {
                case "textarea" -> element.text(typed);
                case "select" -> element.select("option").forEach(o -> {
                    if ((o.hasAttr("value") ? o.attr("value") : o.text()).equals(typed)) o.attr("selected", "selected"); else o.removeAttr("selected");
                });
                default -> element.attr("value", typed);
            }
        }
        return doc.outerHtml();
    }

    /** CSS {@code :hover} and {@code :focus} become classes Core sets on the element under the pointer and the last edited field. */
    static String states(String css) {
        return css == null ? "" : css.replace(":hover", ".vystorm-hover").replace(":focus", ".vystorm-focus");
    }

    /** Must count elements exactly as {@link HtmlRenderer} does, so generated ids match. */
    static boolean interactive(Element e) {
        return switch (e.tagName()) {
            case "a" -> e.hasAttr("href");
            case "button", "textarea", "select" -> true;
            case "input" -> !e.attr("type").equalsIgnoreCase("hidden");
            default -> false;
        };
    }

    // ------------------------------------------------------------------ jobs (one per session at a time)

    /** Result of one background job. */
    private record Result(HtmlFrame frame, byte[] bytes, int top, boolean needsNarrow, HtmlRenderException error) { }

    /** Asks for a new picture: {@code render} = the document changed, else only the window moved. Player's thread. */
    private void request(boolean render) {
        if (closed || fallback) return;
        if (render) wantRender = true; else wantDraw = true;
        if (!busy) start();
    }

    private void start() {
        boolean doRender = wantRender || frame == null;
        wantRender = false;
        wantDraw = false;
        busy = true;
        Inputs in = doRender ? inputs() : null;
        HtmlFrame current = frame;
        int top = viewport == null ? 0 : viewport.top();
        boolean wasNarrow = narrow;
        TileEncoder enc = encoder();
        int width = pageWidth();
        String css = states(screen.css());
        HtmlAssets assets = platform.assets();
        ScreenWidget.MapGrid grid = screen.grid();
        platform.async(() -> {
            Result result;
            try {
                HtmlFrame page = doRender ? renderer.render(document(in), css, assets, width, HtmlRenderer.Limits.DEFAULT) : current;
                int[] size = enc.windowSize(grid);
                if (!wasNarrow && page.page().getHeight() > size[1]) {
                    result = new Result(page, null, 0, true, null);
                } else {
                    int clamped = Math.max(0, Math.min(top, page.page().getHeight() - size[1]));
                    BufferedImage window = window(page.page(), size[0], size[1], clamped);
                    if (page.page().getHeight() > size[1]) strip(window, clamped, size[1], page.page().getHeight());
                    result = new Result(page, enc.encode(window, grid), clamped, false, null);
                }
            } catch (HtmlRenderException e) {
                result = new Result(null, null, 0, false, e);
            } catch (RuntimeException | LinkageError e) {
                result = new Result(null, null, 0, false, new HtmlRenderException("invalid: " + e, e));
            }
            Result done = result;
            platform.onPlayer(() -> finish(done, 0));
        });
    }

    private void finish(Result result, int waited) {
        if (closed || !isOpen()) { busy = false; return; }
        if (result.error() != null) {
            busy = false;
            failed(result.error());
            return;
        }
        if (result.needsNarrow()) {
            narrow = true; // long page: lay it out again beside the scroll strip
            wantRender = true;
            start();
            return;
        }
        ScreenSession session = platform.session().orElse(null);
        if (session == null) { busy = false; return; }
        if (!session.showsMap(MAP_ID)) {
            if (frame == null && waited < FRAME_WAITS) { platform.later(2, () -> finish(result, waited + 1)); return; }
            busy = false;
            fallback = true; // pinned, but this client does not draw the canvas
            showFallback(session);
            return;
        }
        if (errorShown) { session.setLayout(spec.layout()); errorShown = false; }
        frame = result.frame();
        int windowHeight = encoder().windowSize(screen.grid())[1];
        if (viewport == null) viewport = new HtmlViewport(frame.page().getHeight(), windowHeight);
        else viewport.pageHeight(frame.page().getHeight());
        session.setMap(MAP_ID, result.bytes());
        busy = false;
        if (wantRender || wantDraw) start();
    }

    /** The scroll strip on the right of the window: background, thumb at {@code top}, up and down arrows. */
    static void strip(BufferedImage window, int top, int windowHeight, int pageHeight) {
        int x = window.getWidth() - HtmlViewport.STRIP, h = windowHeight;
        var g = window.createGraphics();
        try {
            g.setColor(new java.awt.Color(0x2B2F3A));
            g.fillRect(x, 0, HtmlViewport.STRIP, h);
            int thumbHeight = Math.max(24, h * h / Math.max(h, pageHeight));
            int thumbTop = (int) ((long) top * (h - thumbHeight) / Math.max(1, pageHeight - h));
            g.setColor(new java.awt.Color(0x7A8094));
            g.fillRect(x + 6, thumbTop, HtmlViewport.STRIP - 12, thumbHeight);
            g.setColor(java.awt.Color.WHITE);
            int cx = x + HtmlViewport.STRIP / 2;
            g.fillPolygon(new int[] { cx - 6, cx + 6, cx }, new int[] { 14, 14, 4 }, 3);
            g.fillPolygon(new int[] { cx - 6, cx + 6, cx }, new int[] { h - 14, h - 14, h - 4 }, 3);
        } finally {
            g.dispose();
        }
    }

    private void failed(HtmlRenderException e) {
        if (!platform.admin()) {
            closeNow();
            fallbackOrDialog();
            return;
        }
        ScreenSession session = platform.session().orElse(null);
        if (session == null) return;
        ScreenLayout layout = spec.layout();
        session.setLayout(new ScreenLayout(layout.width(), layout.height(), List.of(ScreenWidget.label("error", 0, 0,
                layout.width(), layout.height(), platform.errorText(screen.id(), e.getMessage())))));
        errorShown = true;
    }

    /** The part of the page shown at scroll offset {@code top}, padded with the page's last row colour. */
    static BufferedImage window(BufferedImage page, int width, int height, int top) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        try {
            int pad = page.getRGB(0, page.getHeight() - 1);
            g.setColor(new java.awt.Color(pad));
            g.fillRect(0, 0, width, height);
            g.drawImage(page, 0, -top, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    // ------------------------------------------------------------------ input

    /** Input handler of the screen spec. Player's thread. */
    public void input(ScreenSession session, ScreenInput input) {
        if (input instanceof ScreenInput.Closed) { closed = true; return; }
        if (fallback) { fallbackInput(session, input); return; }
        if (input instanceof ScreenInput.Scroll scroll) {
            if (viewport != null && viewport.scrollBy(scroll.delta())) request(false);
            return;
        }
        ScreenWidget map = spec.layout().widgets().getFirst();
        if (input instanceof ScreenInput.Pointer pointer && MAP_ID.equals(pointer.widgetId())) {
            int[] window = toWindow(map.mapPixel(pointer.u(), pointer.v(), spec.layout().width(), spec.layout().height()));
            pointerAt(window[0], window[1]);
            return;
        }
        if (!(input instanceof ScreenInput.Click click) || !MAP_ID.equals(click.widgetId())) return;
        HtmlFrame shown = frame;
        if (shown == null || viewport == null) return;
        int[] window = toWindow(map.mapPixel(click.u(), click.v(), spec.layout().width(), spec.layout().height()));
        int windowWidth = encoder().windowSize(screen.grid())[0];
        if (viewport.needsScrollButtons() && window[0] >= windowWidth - HtmlViewport.STRIP) {
            int half = viewport.windowHeight() / 2;
            if (viewport.scrollBy(window[1] < half ? -(half / HtmlViewport.STEP) : half / HtmlViewport.STEP)) request(false);
            return;
        }
        for (HtmlHit hit : shown.hits()) {
            if (!hit.contains(window[0], window[1] + viewport.top())) continue;
            switch (hit.kind()) {
                case LINK, BUTTON, SUBMIT -> screen.onAction().accept(this, new HtmlAction(hit.id(), hit.name(),
                        HtmlAction.Kind.valueOf(hit.kind().name()), hit.value(), form(shown)));
                case INPUT, TEXTAREA -> platform.prompt(hit.name().isEmpty() ? hit.id() : hit.name(), current(hit),
                        typed -> { fields.put(hit.id(), typed); focused = hit.id(); request(true); });
                case SELECT -> {
                    List<String> options = hit.options();
                    if (!options.isEmpty()) fields.put(hit.id(), options.get((options.indexOf(current(hit)) + 1) % options.size()));
                    request(true);
                }
                case CHECKBOX -> { fields.put(hit.id(), Boolean.toString(!checked(hit))); request(true); }
                case RADIO -> {
                    for (HtmlHit other : shown.hits())
                        if (other.kind() == HtmlHit.Kind.RADIO && other.name().equals(hit.name()))
                            fields.put(other.id(), Boolean.toString(other.id().equals(hit.id())));
                    request(true);
                }
            }
            return;
        }
    }

    /**
     * Pointer over the window pixel {@code (x, y)}: links and buttons under it get the hover state, at most
     * {@link #HOVER_INTERVAL_MS} apart; the last change inside that time is shown once the time is up. Player's thread.
     */
    public void pointerAt(int x, int y) {
        HtmlFrame shown = frame;
        if (shown == null || viewport == null) return;
        String over = viewport.hitAt(shown.hits(), x, y)
                .filter(h -> h.kind() == HtmlHit.Kind.LINK || h.kind() == HtmlHit.Kind.BUTTON || h.kind() == HtmlHit.Kind.SUBMIT)
                .map(HtmlHit::id).orElse(null);
        pendingHover = over;
        if (!applyHover()) platform.later(HOVER_INTERVAL_MS / 50 + 1, this::applyHover);
    }

    /** Shows {@link #pendingHover} when it differs and the interval allows; true when nothing is left to do. */
    private boolean applyHover() {
        if (Objects.equals(pendingHover, hovered)) return true;
        long now = platform.now();
        if (now - lastHoverRender < HOVER_INTERVAL_MS) return false;
        lastHoverRender = now;
        hovered = pendingHover;
        request(true);
        return true;
    }

    /**
     * Canvas pixel (from {@code ScreenWidget.mapPixel}) to window pixel. The shader shows each tile's image rows
     * stretched over all 127 rows of the tile and packed pixels two map pixels wide, so both axes scale.
     */
    private int[] toWindow(int[] canvas) {
        TileEncoder enc = encoder();
        int x = canvas[0] * enc.pixelsPerTileWidth() / ScreenWidget.MapGrid.TILE_WIDTH;
        int tileRow = canvas[1] / ScreenWidget.MapGrid.TILE_HEIGHT, inTile = canvas[1] % ScreenWidget.MapGrid.TILE_HEIGHT;
        int y = tileRow * enc.visibleRowsPerTile() + inTile * enc.visibleRowsPerTile() / ScreenWidget.MapGrid.TILE_HEIGHT;
        return new int[] { x, y };
    }

    private String current(HtmlHit hit) { return fields.getOrDefault(hit.id(), hit.value()); }

    private boolean checked(HtmlHit hit) { return fields.containsKey(hit.id()) ? Boolean.parseBoolean(fields.get(hit.id())) : hit.checked(); }

    /** Field values as a browser submits them: text fields and selects always, boxes only when ticked. */
    private Map<String, String> form(HtmlFrame shown) {
        Map<String, String> form = new LinkedHashMap<>();
        for (HtmlHit hit : shown.hits()) {
            String key = hit.name().isEmpty() ? hit.id() : hit.name();
            switch (hit.kind()) {
                case INPUT, TEXTAREA, SELECT -> form.put(key, current(hit));
                case CHECKBOX, RADIO -> { if (checked(hit)) form.put(key, hit.value().isEmpty() ? "on" : hit.value()); }
                default -> { }
            }
        }
        return form;
    }

    // ------------------------------------------------------------------ fallback (no canvas)

    private void showFallback(ScreenSession session) {
        session.trackPointer(MAP_ID, false);
        List<ScreenLayout> pages = HtmlFallbackLayout.pages(Jsoup.parse(documentForViewer()), fields, spec.layout().width(), spec.layout().height());
        fallbackPage = Math.max(0, Math.min(fallbackPage, pages.size() - 1));
        session.setLayout(pages.get(fallbackPage));
    }

    /** The elements of the current document by id, with the form a submit would send. */
    private record Parsed(Map<String, Element> byId, Map<String, String> form) { }

    private Parsed parse() {
        Document doc = Jsoup.parse(documentForViewer());
        Map<String, Element> byId = new LinkedHashMap<>();
        Map<String, String> form = new LinkedHashMap<>();
        int[] counter = { 0 };
        for (Element element : doc.getAllElements()) {
            if (!interactive(element)) continue;
            counter[0]++;
            String id = element.id().isEmpty() ? "el-" + counter[0] : element.id();
            byId.put(id, element);
            String tag = element.tagName(), type = element.attr("type").toLowerCase(java.util.Locale.ROOT);
            String key = element.attr("name").isEmpty() ? id : element.attr("name");
            if (tag.equals("input") && (type.equals("checkbox") || type.equals("radio"))) {
                if (element.hasAttr("checked")) form.put(key, element.hasAttr("value") ? element.attr("value") : "on");
            } else if (tag.equals("textarea") || tag.equals("select") || (tag.equals("input") && !BUTTON_TYPES.contains(type))) {
                form.put(key, tag.equals("textarea") ? element.text() : fieldValue(element));
            }
        }
        return new Parsed(byId, form);
    }

    private void fallbackInput(ScreenSession session, ScreenInput input) {
        if (!(input instanceof ScreenInput.Click click)) return;
        String id = click.widgetId();
        if (HtmlFallbackLayout.NEXT.equals(id) || HtmlFallbackLayout.BACK.equals(id)) {
            fallbackPage += HtmlFallbackLayout.NEXT.equals(id) ? 1 : -1;
            showFallback(session);
            return;
        }
        Parsed parsed = parse();
        Element target = parsed.byId().get(id);
        if (target == null) return;
        if (!activate(id, target, parsed)) showFallback(session);
    }

    /**
     * A click on {@code target} outside the canvas: links and buttons call the plugin, boxes toggle, selects cycle,
     * text fields prompt. Returns true when nothing needs to be drawn again.
     */
    private boolean activate(String id, Element target, Parsed parsed) {
        String tag = target.tagName(), type = target.attr("type").toLowerCase(java.util.Locale.ROOT);
        if (tag.equals("a") || tag.equals("button") || BUTTON_TYPES.contains(type)) {
            HtmlAction.Kind kind = tag.equals("a") ? HtmlAction.Kind.LINK
                    : type.equals("submit") || type.equals("image") ? HtmlAction.Kind.SUBMIT : HtmlAction.Kind.BUTTON;
            screen.onAction().accept(this, new HtmlAction(id, target.attr("name"), kind,
                    tag.equals("a") ? target.attr("href") : target.attr("value"), parsed.form()));
            return true;
        }
        if (type.equals("checkbox")) { fields.put(id, Boolean.toString(!target.hasAttr("checked"))); return false; }
        if (type.equals("radio")) {
            parsed.byId().forEach((otherId, other) -> {
                if (other.attr("type").equalsIgnoreCase("radio") && other.attr("name").equals(target.attr("name")))
                    fields.put(otherId, Boolean.toString(otherId.equals(id)));
            });
            return false;
        }
        String name = target.attr("name").isEmpty() ? id : target.attr("name");
        String current = parsed.form().getOrDefault(name, "");
        if (tag.equals("select")) {
            List<String> options = target.select("option").stream().map(o -> o.hasAttr("value") ? o.attr("value") : o.text()).toList();
            if (!options.isEmpty()) fields.put(id, options.get((options.indexOf(current) + 1) % options.size()));
            return false;
        }
        platform.prompt(name, current, typed -> { fields.put(id, typed); platform.session().ifPresent(this::showFallback); });
        return true;
    }

    private static String fieldValue(Element element) {
        if (!element.tagName().equals("select")) return element.attr("value");
        Element chosen = element.selectFirst("option[selected]");
        if (chosen == null) chosen = element.selectFirst("option");
        return chosen == null ? "" : chosen.hasAttr("value") ? chosen.attr("value") : chosen.text();
    }

    /**
     * When the screen cannot be shown (no pack) or not rendered: the plugin's fallback, else Core's dialog with the
     * page's text, fields and buttons. Player's thread.
     */
    public void fallbackOrDialog() {
        if (screen.fallback() != null) { platform.fallback(); return; }
        Parsed parsed = parse();
        List<HtmlFallbackLayout.Row> rows = HtmlFallbackLayout.rows(Jsoup.parse(documentForViewer()), fields);
        StringBuilder text = new StringBuilder();
        List<DialogField> dialogFields = new ArrayList<>();
        List<String> buttons = new ArrayList<>();
        Map<String, String> buttonIds = new LinkedHashMap<>();
        for (HtmlFallbackLayout.Row row : rows) {
            Element element = parsed.byId().get(row.id());
            if (element == null) { if (!text.isEmpty()) text.append('\n'); text.append(row.text()); continue; }
            String tag = element.tagName(), type = element.attr("type").toLowerCase(java.util.Locale.ROOT);
            String label = element.attr("name").isEmpty() ? row.id() : element.attr("name");
            if (type.equals("checkbox")) dialogFields.add(new DialogField(row.id(), label, Boolean.toString(element.hasAttr("checked")), true));
            else if (tag.equals("textarea") || tag.equals("select") || (tag.equals("input") && !BUTTON_TYPES.contains(type) && !type.equals("radio")))
                dialogFields.add(new DialogField(row.id(), label, tag.equals("textarea") ? element.text() : fieldValue(element), false));
            else if (!type.equals("radio")) { buttons.add(row.text()); buttonIds.putIfAbsent(row.text(), row.id()); }
        }
        platform.dialog(screen.id(), text.toString(), dialogFields, buttons, (label, entered) -> {
            entered.forEach(fields::put);
            String id = buttonIds.get(label);
            Parsed now = parse();
            Element target = id == null ? null : now.byId().get(id);
            if (target != null) activate(id, target, now);
        });
    }

    // ------------------------------------------------------------------ handle (any thread)

    @Override public Player player() { return player; }

    @Override public void update(Map<String, Object> changed) {
        Map<String, Object> copy = new LinkedHashMap<>();
        changed.forEach((k, v) -> copy.put(k, v == null ? "" : v));
        platform.onPlayer(() -> { values.putAll(copy); refresh(); });
    }

    @Override public void setHtml(String document) {
        String next = Objects.requireNonNull(document, "document");
        platform.onPlayer(() -> { html = next; refresh(); });
    }

    private void refresh() {
        if (fallback) platform.session().ifPresent(this::showFallback);
        else request(true);
    }

    @Override public void close() { platform.onPlayer(this::closeNow); }

    private void closeNow() {
        closed = true;
        platform.session().ifPresent(s -> { if (s.isOpen()) s.close(); });
    }

    @Override public boolean isOpen() {
        if (closed) return false;
        return platform.session().map(ScreenSession::isOpen).orElse(false);
    }

    // ------------------------------------------------------------------ text

    private static String plain(Object value) {
        if (value == null) return "";
        if (value instanceof Component component) return PlainTextComponentSerializer.plainText().serialize(component);
        return String.valueOf(value);
    }

    private static String stripLegacy(String text) { return text == null ? "" : text.replaceAll("§[0-9a-fk-orx]", ""); }

    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
