package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.HtmlAction;
import Vystorm.vystorm_core.screen.HtmlScreen;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.html.internal.HtmlAssets;
import Vystorm.vystorm_core.screen.html.internal.HtmlHit;
import Vystorm.vystorm_core.screen.html.internal.HtmlRenderer;
import Vystorm.vystorm_core.screen.html.internal.HtmlSession;
import Vystorm.vystorm_core.screen.html.internal.HtmlViewport;
import Vystorm.vystorm_core.screen.html.internal.MapModeEncoder;
import Vystorm.vystorm_core.screen.html.internal.TileEncoder;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class HtmlSessionTest {
    /** Test platform: async work is queued and run on demand, player-thread work runs at once. */
    static final class FakePlatform implements HtmlSession.Platform {
        final Deque<Runnable> asyncQueue = new ArrayDeque<>();
        final List<String> prompts = new ArrayList<>();
        Consumer<String> lastPromptAnswer;
        ScreenSpec opened;
        ScreenSession session = mock(ScreenSession.class);
        boolean admin;
        int fallbacks;
        Map<String, String> langs = Map.of();
        long now = 1_000_000;
        TileEncoder encoder = new MapModeEncoder();

        FakePlatform() {
            when(session.isOpen()).thenReturn(true);
            when(session.showsMap(anyString())).thenReturn(true);
            when(session.mode()).thenReturn(ScreenSpec.Mode.PINNED);
        }

        @Override public ScreenOpenResult open(ScreenSpec spec) { opened = spec; return ScreenOpenResult.opened(ScreenSpec.Mode.PINNED); }
        @Override public Optional<ScreenSession> session() { return Optional.of(session); }
        @Override public void async(Runnable work) { asyncQueue.add(work); }
        @Override public void onPlayer(Runnable work) {
            boolean was = inAsync;
            inAsync = false;
            playerThreadCalls++;
            try { work.run(); } finally { inAsync = was; }
        }
        @Override public void prompt(String title, String initial, Consumer<String> submit) { prompts.add(title + "=" + initial); lastPromptAnswer = submit; }
        @Override public String resolve(String ref) { return langs.getOrDefault(ref, ref); }
        @Override public boolean admin() { return admin; }
        @Override public void fallback() { fallbacks++; }
        @Override public HtmlAssets assets() { return HtmlAssets.of(getClass().getClassLoader(), null); }
        @Override public TileEncoder encoder() { return encoder; }
        @Override public long now() { return now; }

        boolean inAsync;
        int playerThreadCalls;
        java.util.List<String> dialogButtons = new ArrayList<>();
        java.util.List<String> dialogInputs = new ArrayList<>();
        java.util.function.BiConsumer<String, Map<String, String>> dialogClick;
        @Override public void dialog(String title, String text, java.util.List<HtmlSession.DialogField> fields, java.util.List<String> buttons,
                                     java.util.function.BiConsumer<String, Map<String, String>> clicked) {
            dialogButtons.addAll(buttons);
            fields.forEach(f -> dialogInputs.add(f.key() + "=" + f.initial()));
            dialogClick = clicked;
        }

        void runAsync() {
            while (!asyncQueue.isEmpty()) {
                inAsync = true;
                try { asyncQueue.poll().run(); } finally { inAsync = false; }
            }
        }
    }

    private final Player player = mock(Player.class);

    private HtmlSession open(FakePlatform platform, HtmlScreen screen) {
        HtmlSession session = new HtmlSession(player, screen, new HtmlRenderer(), platform);
        assertTrue(session.open().opened());
        platform.runAsync();
        return session;
    }

    private static HtmlScreen.Builder reference(List<HtmlAction> actions) throws Exception {
        return HtmlScreen.builder("shop", RendererSpikeTest.reference()).onAction((handle, action) -> actions.add(action));
    }

    /** A click in panel units on the canvas pixel (x, y) of the screen's map widget. */
    private static ScreenInput.Click clickAt(ScreenSpec spec, int x, int y) {
        ScreenWidget map = spec.layout().widgets().getFirst();
        double w = spec.layout().width(), h = spec.layout().height();
        double pu = map.u() + (x + 0.5) / map.mapGrid().pixelWidth() * map.width() - w / 2;
        double pv = h / 2 - map.v() - (y + 0.5) / map.mapGrid().pixelHeight() * map.height();
        return new ScreenInput.Click(map.id(), pu, pv, false);
    }

    private static java.awt.Rectangle box(HtmlSession session, String id) {
        return session.hits().stream().filter(h -> h.id().equals(id) || h.name().equals(id)).map(HtmlHit::box).findFirst().orElseThrow();
    }

    @Test
    void opensOneMapWidgetAndSendsAFrame() throws Exception {
        FakePlatform platform = new FakePlatform();
        open(platform, reference(new ArrayList<>()).build());
        assertEquals(1, platform.opened.layout().widgets().size());
        assertEquals(ScreenWidget.Kind.MAP, platform.opened.layout().widgets().getFirst().kind());
        var grid = platform.opened.layout().widgets().getFirst().mapGrid();
        verify(platform.session).setMap(eq(platform.opened.layout().widgets().getFirst().id()), argThatHasLength(grid.pixelWidth() * grid.pixelHeight()));
        verify(platform.session).trackPointer(platform.opened.layout().widgets().getFirst().id(), true);
    }

    private static byte[] argThatHasLength(int length) { return org.mockito.ArgumentMatchers.argThat(b -> b != null && b.length == length); }

    @Test
    void clickOnButtonCallsOnAction() throws Exception {
        FakePlatform platform = new FakePlatform();
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = open(platform, reference(actions).build());
        var buy = box(session, "buy");
        session.input(platform.session, clickAt(platform.opened, buy.x + buy.width / 2, buy.y + buy.height / 2));
        assertEquals(1, actions.size());
        assertEquals("buy", actions.getFirst().elementId());
        assertEquals(HtmlAction.Kind.BUTTON, actions.getFirst().kind());
        assertEquals("1", actions.getFirst().form().get("qty"), "form values travel with every action");
    }

    @Test
    void clickBesideElementsDoesNothing() throws Exception {
        FakePlatform platform = new FakePlatform();
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = open(platform, reference(actions).build());
        session.input(platform.session, clickAt(platform.opened, 600, 5));
        assertTrue(actions.isEmpty());
        assertTrue(platform.prompts.isEmpty());
    }

    @Test
    void clickOnInputPromptsAndRerenders() throws Exception {
        FakePlatform platform = new FakePlatform();
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = open(platform, reference(actions).build());
        var qty = box(session, "qty");
        session.input(platform.session, clickAt(platform.opened, qty.x + 5, qty.y + 5));
        assertEquals(List.of("qty=1"), platform.prompts);
        platform.lastPromptAnswer.accept("7");
        platform.runAsync();
        verify(platform.session, times(2)).setMap(anyString(), any());
        var buy = box(session, "buy");
        session.input(platform.session, clickAt(platform.opened, buy.x + 3, buy.y + 3));
        assertEquals("7", actions.getFirst().form().get("qty"));
    }

    @Test
    void valuesAreEscapedAndLangRefsResolvedPerViewer() throws Exception {
        FakePlatform platform = new FakePlatform();
        platform.langs = Map.of("{lang:shop:greet}", "Hola");
        HtmlSession session = open(platform, HtmlScreen.builder("t", "<p id='a'>{name}</p><p>{lang:shop:greet}</p><p>{missing}</p>")
                .value("name", "<b>x</b>").build());
        String document = session.documentForViewer();
        assertTrue(document.contains("&lt;b&gt;x&lt;/b&gt;"), document);
        assertTrue(document.contains("Hola"), document);
        assertTrue(document.contains("{missing}"), "unknown names stay visible: " + document);
    }

    @Test
    void closedOrQuitDuringRenderSendsNothing() throws Exception {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = new HtmlSession(player, reference(new ArrayList<>()).build(), new HtmlRenderer(), platform);
        session.open();
        when(platform.session.isOpen()).thenReturn(false);
        assertDoesNotThrow(platform::runAsync);
        verify(platform.session, never()).setMap(anyString(), any());
        assertFalse(session.isOpen());
    }

    private static final String LONG_PAGE = "<html><head><style>body{margin:0} .row{height:100px;border-bottom:1px solid #000}"
            + " #last:hover{background:#ff0000}</style></head><body>"
            + "<div class='row'>1</div><div class='row'>2</div><div class='row'>3</div><div class='row'>4</div><div class='row'>5</div>"
            + "<div class='row'>6</div><div class='row'>7</div><button id='last' style='width:200px;height:60px'>Last</button></body></html>";

    @Test
    void scrollMovesTheWindowWithoutRenderingAgain() {
        FakePlatform platform = new FakePlatform();
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = new HtmlSession(player, HtmlScreen.builder("long", LONG_PAGE).onAction((h, a) -> actions.add(a)).build(), new CountingRenderer(), platform);
        session.open();
        platform.runAsync();
        var last = box(session, "last");
        assertTrue(last.y > 508, "button below the first window: " + last);
        int renders = CountingRenderer.calls;
        session.input(platform.session, new ScreenInput.Scroll(10));
        platform.runAsync();
        assertEquals(renders, CountingRenderer.calls, "scrolling re-uses the rendered page");
        verify(platform.session, times(2)).setMap(anyString(), any());
        int top = session.viewport().top();
        assertTrue(top > 0);
        session.input(platform.session, clickAt(platform.opened, last.x + 5, last.y + 5 - top));
        assertEquals("last", actions.getFirst().elementId());
    }

    @Test
    void longPagesGetScrollButtonsThatWork() {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = open(platform, HtmlScreen.builder("long", LONG_PAGE).build());
        assertTrue(session.viewport().needsScrollButtons());
        int width = platform.opened.layout().widgets().getFirst().mapGrid().pixelWidth();
        assertTrue(session.pageWidth() <= width - HtmlViewport.STRIP, "page laid out beside the strip");
        session.input(platform.session, clickAt(platform.opened, width - 5, 500));
        assertTrue(session.viewport().top() > 0, "the lower half of the strip scrolls down");
        session.input(platform.session, clickAt(platform.opened, width - 5, 5));
        assertEquals(0, session.viewport().top(), "the upper half scrolls up");
    }

    @Test
    void hoverRedrawsAreThrottled() throws Exception {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = open(platform, reference(new ArrayList<>()).build());
        var buy = box(session, "buy");
        var more = box(session, "more");
        int renders = 0;
        for (int i = 0; i < 10; i++) {
            platform.now += 100;
            var target = i % 2 == 0 ? buy : more;
            session.pointerAt(target.x + 2, target.y + 2);
            renders += platform.asyncQueue.size();
            platform.runAsync();
        }
        assertTrue(renders <= 4, "hover renders in one second: " + renders);
    }

    @Test
    void hoverAppliesTheHoverRuleOfThatElementOnly() {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = open(platform, HtmlScreen.builder("long", LONG_PAGE).build());
        session.input(platform.session, new ScreenInput.Scroll(10));
        var last = box(session, "last");
        platform.now += 1000;
        session.pointerAt(last.x + 5, last.y + 5 - session.viewport().top());
        String document = session.documentForViewer();
        assertTrue(document.contains("vystorm-hover"), document);
        assertFalse(document.contains(":hover"), "hover rules rewritten to the class");
    }

    @Test
    void switchesToFallbackWhenMapNotDrawn() throws Exception {
        FakePlatform platform = new FakePlatform();
        when(platform.session.showsMap(anyString())).thenReturn(false);
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = open(platform, reference(actions).build());
        platform.runAsync();
        verify(platform.session, never()).setMap(anyString(), any());
        verify(platform.session).setLayout(org.mockito.ArgumentMatchers.argThat(layout ->
                layout.widgets().stream().anyMatch(w -> w.id().equals("buy") && w.kind() == ScreenWidget.Kind.BUTTON)));
        session.input(platform.session, new ScreenInput.Click("buy", 0, 0, false));
        assertEquals("buy", actions.getFirst().elementId());
        assertEquals(HtmlAction.Kind.BUTTON, actions.getFirst().kind());
        session.input(platform.session, new ScreenInput.Click("el-3", 0, 0, false));
        assertEquals(List.of("qty=1"), platform.prompts);
    }

    /**
     * Canvas pixel (as {@code ScreenWidget.mapPixel} reports it) of window pixel (x, y): the shader stretches each
     * tile's image rows over the whole tile and draws packed pixels two map pixels wide.
     */
    private static int[] canvasOf(TileEncoder encoder, int x, int y) {
        int tileY = y / encoder.visibleRowsPerTile(), inY = y % encoder.visibleRowsPerTile();
        int canvasY = tileY * 127 + (int) Math.floor((inY + 0.5) * 127.0 / encoder.visibleRowsPerTile());
        return new int[] { x * (128 / encoder.pixelsPerTileWidth()), canvasY };
    }

    @Test
    void canvasKeepsSquarePixelsForEveryMode() throws Exception {
        for (TileEncoder encoder : new TileEncoder[] {new MapModeEncoder(), new Vystorm.vystorm_core.screen.html.internal.PaletteEncoder(),
                new Vystorm.vystorm_core.screen.html.internal.TrueColorEncoder()}) {
            FakePlatform platform = new FakePlatform();
            platform.encoder = encoder;
            open(platform, reference(new ArrayList<>()).build());
            ScreenWidget map = platform.opened.layout().widgets().getFirst();
            int[] window = encoder.windowSize(map.mapGrid());
            assertEquals((double) window[0] / window[1], map.width() / map.height(), 1e-9, encoder.id());
        }
    }

    @Test
    void clicksHitTheRightElementInPaletteAndTruecolorModes() throws Exception {
        for (TileEncoder encoder : new TileEncoder[] {new Vystorm.vystorm_core.screen.html.internal.PaletteEncoder(),
                new Vystorm.vystorm_core.screen.html.internal.TrueColorEncoder()}) {
            FakePlatform platform = new FakePlatform();
            platform.encoder = encoder;
            List<HtmlAction> actions = new ArrayList<>();
            HtmlSession session = open(platform, reference(actions).build());
            var buy = box(session, "buy");
            int[] canvas = canvasOf(encoder, buy.x + buy.width / 2, buy.y + buy.height / 2);
            session.input(platform.session, clickAt(platform.opened, canvas[0], canvas[1]));
            assertEquals("buy", actions.isEmpty() ? null : actions.getFirst().elementId(), encoder.id());
        }
    }

    @Test
    void pinnedScreenWhoseFramesAppearLaterStillGetsTheCanvas() throws Exception {
        // Core spawns the map frames a moment after open: showsMap is false right after open, true when the frame arrives
        FakePlatform platform = new FakePlatform();
        when(platform.session.showsMap(anyString())).thenReturn(false, false, true);
        HtmlSession session = new HtmlSession(player, reference(new ArrayList<>()).build(), new HtmlRenderer(), platform);
        session.open();
        platform.runAsync();
        verify(platform.session).setMap(anyString(), any());
        verify(platform.session, never()).setLayout(any());
    }

    @Test
    void floatingScreensUseTheFallbackAtOnce() throws Exception {
        FakePlatform platform = new FakePlatform();
        when(platform.session.mode()).thenReturn(ScreenSpec.Mode.FLOATING);
        open(platform, reference(new ArrayList<>()).build());
        assertTrue(platform.asyncQueue.isEmpty(), "no render for a floating screen");
        verify(platform.session).setLayout(any());
    }

    // ------------------------------------------------------------------ final review fixes

    /** An encoder that records on which side it ran. */
    private static TileEncoder recording(FakePlatform platform, List<Boolean> asyncFlags) {
        MapModeEncoder real = new MapModeEncoder();
        return new TileEncoder() {
            public String id() { return real.id(); }
            public int visibleRowsPerTile() { return real.visibleRowsPerTile(); }
            public int pixelsPerTileWidth() { return real.pixelsPerTileWidth(); }
            public byte[] encode(java.awt.image.BufferedImage window, ScreenWidget.MapGrid grid) { asyncFlags.add(platform.inAsync); return real.encode(window, grid); }
        };
    }

    @Test
    void encodingNeverRunsOnThePlayerThread() throws Exception {
        FakePlatform platform = new FakePlatform();
        List<Boolean> flags = new ArrayList<>();
        platform.encoder = recording(platform, flags);
        HtmlSession session = open(platform, HtmlScreen.builder("long", LONG_PAGE).build());
        session.input(platform.session, new ScreenInput.Scroll(3));
        platform.runAsync();
        session.pointerAt(5, 5);
        platform.runAsync();
        assertFalse(flags.isEmpty());
        assertTrue(flags.stream().allMatch(b -> b), "every encode inside an async job: " + flags);
    }

    @Test
    void oneRenderInFlightPerSessionAndTheLatestStateWins() throws Exception {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = new HtmlSession(player, HtmlScreen.builder("t", "<p>{n}</p>").value("n", "first").build(), new HtmlRenderer(), platform);
        session.open();
        for (int i = 0; i < 10; i++) session.update(Map.of("n", "v" + i));
        assertEquals(1, platform.asyncQueue.size(), "requests while a render runs are merged");
        platform.runAsync();
        assertTrue(session.documentForViewer().contains("v9"));
        verify(platform.session, times(2)).setMap(anyString(), any());
    }

    @Test
    void updateFromAnyThreadIsHandedToThePlayerThread() throws Exception {
        FakePlatform platform = new FakePlatform();
        HtmlSession session = open(platform, reference(new ArrayList<>()).build());
        int before = platform.playerThreadCalls;
        session.update(Map.of("x", "y"));
        session.setHtml("<p>new</p>");
        session.close();
        assertTrue(platform.playerThreadCalls >= before + 3, "update, setHtml and close go through onPlayer");
    }

    private static final String BOXES = "<html><body style='margin:0'><input type='checkbox' name='agree' value='yes' style='width:30px;height:30px'/>"
            + "<input type='radio' name='size' value='s' checked style='width:30px;height:30px'/><input type='radio' name='size' value='l' style='width:30px;height:30px'/>"
            + "<button id='send'>Send</button></body></html>";

    @Test
    void checkboxesAndRadiosToggleAndOnlyCheckedOnesAreInTheForm() throws Exception {
        FakePlatform platform = new FakePlatform();
        List<HtmlAction> actions = new ArrayList<>();
        HtmlSession session = open(platform, HtmlScreen.builder("boxes", BOXES).onAction((h, a) -> actions.add(a)).build());
        var send = box(session, "send");
        session.input(platform.session, clickAt(platform.opened, send.x + 2, send.y + 2));
        assertFalse(actions.getFirst().form().containsKey("agree"), "unchecked box is not in the form");
        assertEquals("s", actions.getFirst().form().get("size"));
        var agree = box(session, "agree");
        session.input(platform.session, clickAt(platform.opened, agree.x + 5, agree.y + 5));
        platform.runAsync();
        var large = session.hits().stream().filter(h -> "l".equals(h.value())).findFirst().orElseThrow().box();
        session.input(platform.session, clickAt(platform.opened, large.x + 5, large.y + 5));
        platform.runAsync();
        assertTrue(platform.prompts.isEmpty(), "boxes toggle, no text prompt");
        send = box(session, "send");
        session.input(platform.session, clickAt(platform.opened, send.x + 2, send.y + 2));
        assertEquals("yes", actions.getLast().form().get("agree"));
        assertEquals("l", actions.getLast().form().get("size"), "one radio per name");
    }

    @Test
    void withoutPluginFallbackPlayersGetCoresDialog() throws Exception {
        FakePlatform platform = new FakePlatform();
        when(platform.session.mode()).thenReturn(ScreenSpec.Mode.FLOATING);
        HtmlSession session = new HtmlSession(player, reference(new ArrayList<>()).build(), new HtmlRenderer(), platform);
        session.fallbackOrDialog();
        assertTrue(platform.dialogButtons.contains("Kaufen"), platform.dialogButtons.toString());
        assertTrue(platform.dialogInputs.contains("el-3=1"), platform.dialogInputs.toString());
    }

    @Test
    void capabilityAndManagerEntryExist() throws Exception {
        assertEquals("0.90.0", Vystorm.vystorm_core.CoreApi.capabilities().get("screen-html"));
        var method = Vystorm.vystorm_core.screen.ScreensInterface.class.getMethod("openHtml",
                org.bukkit.plugin.Plugin.class, Player.class, HtmlScreen.class);
        assertTrue(method.isDefault());
        assertEquals(Vystorm.vystorm_core.screen.HtmlScreenHandle.class, method.getReturnType());
    }

    @Test
    void renderErrorShowsErrorToAdminsAndFallbackToPlayers() {
        String huge = "<p>" + "x".repeat(300_000) + "</p>";
        FakePlatform player = new FakePlatform();
        new HtmlSession(this.player, HtmlScreen.builder("t", huge).fallback(p -> { }).build(), new HtmlRenderer(), player).open();
        player.runAsync();
        assertEquals(1, player.fallbacks, "the plugin's fallback");
        FakePlatform plain = new FakePlatform();
        new HtmlSession(this.player, HtmlScreen.builder("t", huge).build(), new HtmlRenderer(), plain).open();
        plain.runAsync();
        assertNotNull(plain.dialogClick, "without a plugin fallback: Core's dialog");
        FakePlatform admin = new FakePlatform();
        admin.admin = true;
        new HtmlSession(this.player, HtmlScreen.builder("t", huge).build(), new HtmlRenderer(), admin).open();
        admin.runAsync();
        assertEquals(0, admin.fallbacks);
        verify(admin.session).setLayout(org.mockito.ArgumentMatchers.argThat(layout -> layout.widgets().stream()
                .anyMatch(w -> String.valueOf(w.text()).contains("too large"))));
    }

    /** Counts real renders (scrolling must not render again). */
    static final class CountingRenderer extends HtmlRenderer {
        static int calls;
        @Override public Vystorm.vystorm_core.screen.html.internal.HtmlFrame render(String html, String css, HtmlAssets assets, int widthPx, Limits limits)
                throws Vystorm.vystorm_core.screen.html.internal.HtmlRenderException {
            calls++;
            return super.render(html, css, assets, widthPx, limits);
        }
    }
}
