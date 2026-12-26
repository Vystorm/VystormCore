package Vystorm.vystorm_core.screen.internal;

import static Vystorm.vystorm_core.screen.internal.ScreenLayoutDiff.hasBox;

import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Session store and logic of Vystorm Screens (since 0.57.0). Bukkit events reach it through {@link ScreenListener};
 * entity spawning goes through {@link ScreenEntities} so the logic is testable without a server. Server thread only.
 */
public final class ScreenRuntime {
    /** Distance of PINNED panels and the pointer (blocks); panel units are blocks at this distance. */
    public static final double PINNED_DISTANCE = 1.0;
    /** Distance of FLOATING screens (blocks). */
    public static final double FLOATING_DISTANCE = 2.5;
    static final long COMBAT_MILLIS = 5_000;
    static final String PACK_MODULE = ScreenShader.MODULE;
    /** Text display line height in blocks at scale 1 (10 px of 1/40 block). */
    static final double LINE = 0.25;
    /** Tallest text line of a widget (panel units). */
    public static final double TEXT_MAX = 0.08;
    /** The panel box is this much wider and higher than its layout (panel units). */
    public static final double PANEL_BORDER = 0.06;
    /** One text pixel in blocks at scale 1, and the solid glyph's size (8 px). */
    static final double PIXEL = 1.0 / 40, GLYPH = 8 * PIXEL;
    /** PINNED backdrop: wide enough for ultrawide screens (about ±79° at distance 1), slightly behind the panel. */
    static final double BACKDROP_WIDTH = 14, BACKDROP_HEIGHT = 8, BACKDROP_DEPTH = 0.15;

    private static ScreenRuntime instance;

    /** Advance of one character in the default Minecraft font (glyph width + 1), including the symbol glyphs of labels. */
    static int glyphAdvance(char ch) {
        if (ch == '\u2026' || ch >= '\u2010' && ch <= '\u2027') return 7;   // ellipsis and typographic dashes
        if (ch >= '\u2000' && ch < '\u2E80') return 9;                         // symbol glyphs from the unifont fallback
        return HudGlyphs.advance(ch);
    }

    /** Width of a line in the default Minecraft font, in text pixels: the real advance of every glyph plus the 2 px padding. */
    public static int textWidth(String text) {
        int px = 2; // background padding
        for (int i = 0; i < text.length(); i++) px += glyphAdvance(text.charAt(i));
        return px;
    }

    /**
     * 0.74.0: {@link #textWidth(String)} of a component, plus one text pixel per bold glyph (the font draws bold one
     * pixel wider). Without it a bold title was placed for its plain width: the text display grew to both sides and a
     * START-aligned bold title ran left over the page icon.
     */
    public static int textWidth(net.kyori.adventure.text.Component text) {
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(text);
        return textWidth(plain) + boldAdvance(text);
    }

    private static int labelAdvance(String plain, boolean terminal) {
        return textWidth(plain);
    }

    private static double preferredScale(double height) {
        return Math.max(.05, height / LINE * .8);
    }

    /** Natural centred label width in panel units, including the text display's padding. */
    public static double naturalLabelWidth(Component label, double height, double pixelStep) {
        double preferred = preferredScale(height);
        double scale = pixelStep > 0 ? Math.max(TerminalLayout.textScale(preferred, Double.POSITIVE_INFINITY, pixelStep), minimumScale(preferred, pixelStep)) : preferred;
        return textWidth(label) * PIXEL * scale;
    }

    /** Width of a plain text in panel units at line height {@code height}, at the scale the runtime draws it (snapped, above the floor). */
    public static double naturalTextWidth(String text, double height, double pixelStep) {
        double preferred = preferredScale(height);
        double scale = pixelStep > 0 ? Math.max(TerminalLayout.textScale(preferred, Double.POSITIVE_INFINITY, pixelStep), minimumScale(preferred, pixelStep)) : preferred;
        return textWidth(text) * PIXEL * scale;
    }

    static double fittedScale(ScreenWidget widget, double limit, double pixelStep, boolean hub, boolean sidebar) {
        double height = widget.textHeight() > 0 ? widget.textHeight() : Math.min(widget.height(), TEXT_MAX);
        double preferred = preferredScale(height);
        boolean fixed = isFixedText(widget, hub, sidebar);
        double ceiling = fixed ? Double.POSITIVE_INFINITY : limit;
        if (pixelStep <= 0) return fixed ? Math.min(preferred, ceiling) : Math.max(Math.min(preferred, ceiling), minimumScale(preferred, pixelStep));
        double snapped = TerminalLayout.textScale(preferred, ceiling, pixelStep);
        // A whole framebuffer pixel can exceed the requested font size on small-window profiles.
        // Keep the entire label when a modest reduction from its intended size suffices.
        if (!fixed && snapped > limit && limit >= preferred * .85) return limit;
        if (fixed) return snapped;
        double floor = Math.max(snapped, minimumScale(preferred, pixelStep));
        // 0.88.4 (GUI matrix): the readable floor keeps two pixel steps, which on a 1280x720 window is about 1.4 times the
        // intended size; short captions ("Herbarium", "Overview" tabs) were cut although a size between one and two steps
        // shows them whole. Such a size is used when the WHOLE text fits there; otherwise the floor and the ellipsis stay.
        if (floor > limit && limit >= shrinkFloor(preferred, pixelStep)) return limit;
        return floor;
    }

    /** Pixel steps (framebuffer pixels per font texel) a shrunk label keeps at least, so it never gets one-pixel text. */
    static final double SHRINK_STEPS = 1.25;

    /** Smallest scale a label may shrink to so that its whole text fits (0.88.4): not below the share nor 1.25 pixel steps. */
    static double shrinkFloor(double preferred, double pixelStep) {
        return Math.max(preferred * MIN_TEXT_SHARE, SHRINK_STEPS * pixelStep * 1.02);
    }

    /** Smallest share of the intended text size a label may be shrunk to; longer text is ellipsized instead. */
    static final double MIN_TEXT_SHARE = 0.7;

    private static boolean isFixedText(ScreenWidget widget, boolean hub, boolean sidebar) {
        return widget.textHeight() > 0 && (sidebar && widget.id().startsWith("equipment-") ||
                hub && (widget.kind() == ScreenWidget.Kind.BUTTON || widget.id().endsWith("-name")));
    }

    /** The readable floor for text intended at {@code preferred}: text that does not fit at it is ellipsized. */
    static double minimumScale(double preferred, double pixelStep) {
        double floor = preferred * MIN_TEXT_SHARE;
        if (pixelStep <= 0) return floor;
        // One framebuffer pixel per font texel is crisp but unreadable on a small window: keep two steps if the label was meant for them.
        double intended = TerminalLayout.textScale(preferred, Double.POSITIVE_INFINITY, pixelStep);
        return Math.max(TerminalLayout.textScale(floor, Double.POSITIVE_INFINITY, pixelStep), Math.min(intended, 2 * pixelStep * 1.02));
    }

    /**
     * Centred labels that sit in one row (same top, height and text size, e.g. the icon labels of a menu grid or filter
     * chips) share the smallest scale any of them needs, never below {@link #minimumScale}; the longest labels are then
     * ellipsized instead of being drawn in another size than their neighbours.
     */
    static double rowScale(ScreenWidget widget, java.util.Collection<ScreenWidget> all, boolean terminal, double pixelStep,
                           boolean hub, boolean sidebar) {
        double scale = fittedScale(widget, fitLimit(widget, all, pixelStep, hub, sidebar), pixelStep, hub, sidebar);
        if (widget.align() != ScreenWidget.Align.CENTER || isFixedText(widget, hub, sidebar)) return scale;
        for (ScreenWidget other : all) {
            if (other == widget || other.align() != ScreenWidget.Align.CENTER || other.kind() != widget.kind()
                    || other.text() == null || Math.abs(other.v() - widget.v()) > 1e-6
                    || Math.abs(other.height() - widget.height()) > 1e-6
                    || Math.abs(other.textHeight() - widget.textHeight()) > 1e-6 || isFixedText(other, hub, sidebar)) continue;
            scale = Math.min(scale, fittedScale(other, fitLimit(other, all, pixelStep, hub, sidebar), pixelStep, hub, sidebar));
        }
        return scale;
    }

    /** Right-aligned values up to this many characters are never ellipsized; the labels left of them yield room. */
    static final int SHORT_VALUE_CHARS = 12;

    private static Component textOf(ScreenWidget widget) {
        return widget.text() instanceof Component c ? c : Component.text(String.valueOf(widget.text()));
    }

    static boolean shortValue(ScreenWidget w) {
        if (w.align() != ScreenWidget.Align.END || w.text() == null) return false;
        String plain = InventoryScreenLayout.plain(textOf(w));
        return !plain.isEmpty() && plain.length() <= SHORT_VALUE_CHARS && plain.indexOf('\n') < 0;
    }

    /** Side padding of a start/end-aligned label: 5% of its box, at most {@link #LABEL_PAD_MAX} on each side. */
    static final double LABEL_PAD_SHARE = 0.05, LABEL_PAD_MAX = 0.02;

    private static double padOf(ScreenWidget w) {
        return w.align() == ScreenWidget.Align.CENTER ? 0 : Math.min(LABEL_PAD_MAX, w.width() * LABEL_PAD_SHARE);
    }

    /**
     * 0.89.0: the smallest box width in which a start-aligned label shows a text of natural width {@code textWidth}
     * whole, padding on both sides included (the inverse of {@link #padOf}). Layouts that size a column to its text
     * (the key column of a key/value block) use this, so the padding never eats the last letters.
     */
    public static double startLabelBox(double textWidth) {
        if (textWidth <= 0) return 0;
        return Math.min(textWidth / (1 - 2 * LABEL_PAD_SHARE), textWidth + 2 * LABEL_PAD_MAX);
    }

    /** Width of the widest line of a text, in text pixels (padding and bold included). */
    static int blockAdvance(Component text) {
        int widest = 0;
        for (String line : InventoryScreenLayout.plain(text).split("\n", -1)) widest = Math.max(widest, textWidth(line));
        return widest + boldAdvance(text);
    }

    /** The best split of a caption into two lines at a space (the widest line as narrow as possible), or null. */
    static String[] splitInTwo(String plain) {
        if (plain.indexOf('\n') >= 0) return null;
        String[] best = null;
        int bestWidth = Integer.MAX_VALUE;
        for (int i = plain.indexOf(' '); i >= 0; i = plain.indexOf(' ', i + 1)) {
            String a = plain.substring(0, i).stripTrailing(), b = plain.substring(i + 1).stripLeading();
            if (a.isEmpty() || b.isEmpty()) continue;
            int w = Math.max(textWidth(a), textWidth(b));
            if (w < bestWidth) { bestWidth = w; best = new String[] {a, b}; }
        }
        return best;
    }

    /** A centred caption may take a second line when its box is tall enough (a menu tile: caption under the icon). */
    static boolean canWrap(ScreenWidget w) {
        if (w.align() != ScreenWidget.Align.CENTER || w.kind() != ScreenWidget.Kind.BUTTON && w.kind() != ScreenWidget.Kind.LABEL) return false;
        double height = w.textHeight() > 0 ? w.textHeight() : Math.min(w.height(), TEXT_MAX);
        return w.height() >= 3 * 9 * PIXEL * preferredScale(height);
    }

    /** Room for the text of a widget: its box, less what right-aligned values of the same row need beyond their own box. */
    static double availableWidth(ScreenWidget w, java.util.Collection<ScreenWidget> all, double pixelStep, boolean hub, boolean sidebar) {
        double available = w.width() - 2 * padOf(w);
        if (shortValue(w)) return available;
        if (w.align() == ScreenWidget.Align.END) return available + roomOnTheLeft(w, all, pixelStep, hub, sidebar);
        double right = w.u() + w.width();
        for (ScreenWidget other : all) {
            if (other == w || !shortValue(other) || other.u() < w.u() || other.v() >= w.v() + w.height() || w.v() >= other.v() + other.height()) continue;
            double scale = fittedScale(other, Double.POSITIVE_INFINITY, pixelStep, hub, sidebar);
            double need = blockAdvance(textOf(other)) * PIXEL * scale + 2 * padOf(other);
            double left = other.u() + other.width() - need;
            if (left < right) available = Math.min(available, available - (right - left));
        }
        return Math.max(0, available);
    }

    /** Gap kept between a right-aligned value that grows to the left and the text before it, in panel units. */
    static final double VALUE_GAP = 0.03;

    /**
     * 0.88.4: free room left of a right-aligned value that is too long to be a short value ("0 values changed" in the
     * Plugin settings list was cut to "0 values c…" while the row was empty up to the plugin name): up to the drawn end of
     * the nearest start-aligned text of the same row (its box may overlap), or the panel edge when there is none. The
     * value keeps its own box when another text of the row lies left of it at a different alignment.
     */
    static double roomOnTheLeft(ScreenWidget w, java.util.Collection<ScreenWidget> all, double pixelStep, boolean hub, boolean sidebar) {
        double edge = 0;   // the panel's left edge (u = 0)
        for (ScreenWidget other : all) {
            if (other == w || other.kind() == ScreenWidget.Kind.FILL || other.u() >= w.u() || other.v() >= w.v() + w.height() || w.v() >= other.v() + other.height()) continue;
            // the row card or a box that holds this value is no neighbour
            if (other.u() <= w.u() && other.u() + other.width() >= w.u() + w.width() && other.v() <= w.v() && other.v() + other.height() >= w.v() + w.height() && other.align() != ScreenWidget.Align.START) continue;
            boolean text = other.text() != null && !InventoryScreenLayout.plain(textOf(other)).isBlank();
            if (!text || other.align() != ScreenWidget.Align.START || other.kind() == ScreenWidget.Kind.ICON || other.kind() == ScreenWidget.Kind.MAP) {
                edge = Math.max(edge, Math.min(w.u(), other.u() + other.width()));   // its whole box is taken
                continue;
            }
            double scale = fittedScale(other, Double.POSITIVE_INFINITY, pixelStep, hub, sidebar);
            double end = other.u() + padOf(other) + blockAdvance(textOf(other)) * PIXEL * scale;
            edge = Math.max(edge, Math.min(other.u() + other.width(), end));
        }
        return Math.max(0, w.u() - (edge + VALUE_GAP));
    }

    /** Largest scale at which the whole text fits its widget (a short value never limits itself; a wrappable caption may use two lines). */
    static double fitLimit(ScreenWidget widget, java.util.Collection<ScreenWidget> all, double pixelStep, boolean hub, boolean sidebar) {
        if (shortValue(widget)) return Double.POSITIVE_INFINITY;
        Component text = textOf(widget);
        String plain = InventoryScreenLayout.plain(text);
        double advance = blockAdvance(text);
        if (canWrap(widget)) {
            String[] two = splitInTwo(plain);
            if (two != null) advance = Math.min(advance, Math.max(textWidth(two[0]), textWidth(two[1])));
        }
        double width = advance * PIXEL;
        return width <= 0 ? Double.POSITIVE_INFINITY : availableWidth(widget, all, pixelStep, hub, sidebar) / width;
    }

    private static Component ellipsize(Component text, int maxWidth, boolean terminal) {
        Component marker = Component.text("…").style(text.style());
        int remaining = maxWidth - labelAdvance("…", terminal) - boldAdvance(marker);
        if (remaining < 0) return Component.empty();
        return Component.empty().append(fittingPrefix(text, false, terminal, new int[] {remaining})).append(marker);
    }

    /** Keep styled runs intact and stop the whole prefix at the first glyph that exceeds the budget. */
    private static Component fittingPrefix(Component node, boolean inheritedBold, boolean terminal, int[] remaining) {
        var decoration = node.decoration(net.kyori.adventure.text.format.TextDecoration.BOLD);
        boolean bold = decoration == net.kyori.adventure.text.format.TextDecoration.State.NOT_SET ? inheritedBold
                : decoration == net.kyori.adventure.text.format.TextDecoration.State.TRUE;
        Component prefix = node.children(List.of());
        if (prefix instanceof net.kyori.adventure.text.TextComponent run) {
            String content = run.content();
            int end = 0;
            while (end < content.length()) {
                int next = content.offsetByCodePoints(end, 1);
                String glyph = content.substring(end, next);
                remaining[0] -= labelAdvance(glyph, terminal) - 2;
                if (bold && !glyph.equals(" ") && !glyph.equals("\n")) remaining[0] -= glyph.length();
                if (remaining[0] < 0) return run.content(content.substring(0, end));
                end = next;
            }
        } else {
            // A client-translated component can only be kept or dropped as a whole.
            remaining[0] -= labelAdvance(InventoryScreenLayout.plain(prefix), terminal) - 2;
            if (remaining[0] < 0) return Component.empty();
        }
        for (Component child : node.children()) {
            prefix = prefix.append(fittingPrefix(child, bold, terminal, remaining));
            if (remaining[0] < 0) break;
        }
        return prefix;
    }

    private static int boldAdvance(Component text) {
        int[] bold = {0};
        countBold(text, false, bold);
        return bold[0];
    }

    private static void countBold(net.kyori.adventure.text.Component c, boolean inherited, int[] out) {
        net.kyori.adventure.text.format.TextDecoration.State s = c.decoration(net.kyori.adventure.text.format.TextDecoration.BOLD);
        boolean bold = s == net.kyori.adventure.text.format.TextDecoration.State.TRUE || (s == net.kyori.adventure.text.format.TextDecoration.State.NOT_SET && inherited);
        if (bold && c instanceof net.kyori.adventure.text.TextComponent t) {
            String content = t.content();
            for (int i = 0; i < content.length(); i++) if (content.charAt(i) != ' ' && content.charAt(i) != '\n') out[0]++;
        }
        for (net.kyori.adventure.text.Component child : c.children()) countBold(child, bold, out);
    }

    private final Plugin core;
    private final ScreenEntities entities;
    private final LongSupplier clock;
    private final Predicate<Player> packLoaded;
    private final Predicate<Player> classic;
    private final NamespacedKey tag;
    // Folia (0.88.0): every map keyed by player is touched from that player's region thread; several run at once
    private final Map<UUID, Session> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDamage = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.function.Consumer<Runnable> later;
    /** Client-only frames for PINNED map widgets (since 0.59.0); none until {@link #useMaps}. */
    private ScreenMapFrames maps = ScreenMapFrames.NONE;

    /** Enables map widgets in PINNED screens with these frames (the live server passes {@link ScreenMapFrames.Packets}). */
    public void useMaps(ScreenMapFrames frames) { this.maps = frames == null ? ScreenMapFrames.NONE : frames; }

    /** Runs a task on the thread that owns a player, after {@code delayTicks} (0: his next tick). */
    @FunctionalInterface
    public interface PlayerTasks { void run(Player player, long delayTicks, Runnable task); }

    /**
     * Folia (0.88.0): set only on region-threaded servers. Every delayed task about a player (the visual build, the
     * wheel, the canvas ticks, the rotation follow) then runs on that player's own thread instead of the main-thread
     * schedulers given above; on other servers it stays null and nothing changes.
     */
    private volatile PlayerTasks playerTasks;

    public void playerThreads(PlayerTasks tasks) {
        this.playerTasks = tasks;
        hud.playerThread(tasks == null ? null : (player, task) -> tasks.run(player, 0L, task));
    }

    /** {@link #later} for work about this player. */
    private void laterFor(Player player, Runnable task) { laterFor(player, 2L, task); }

    private void laterFor(Player player, long ticks, Runnable task) {
        PlayerTasks own = playerTasks;
        if (own != null) own.run(player, ticks, task);
        else later.accept(task);
    }

    public ScreenRuntime(Plugin core, ScreenEntities entities, LongSupplier clock, Predicate<Player> packLoaded, Predicate<Player> classic) {
        this(core, entities, clock, packLoaded, classic, Runnable::run);
    }

    /** {@code later} runs the visual build a few ticks after mounting, when the eye position is final. */
    public ScreenRuntime(Plugin core, ScreenEntities entities, LongSupplier clock, Predicate<Player> packLoaded, Predicate<Player> classic,
                         java.util.function.Consumer<Runnable> later) {
        this.later = later;
        this.core = core;
        this.entities = entities;
        this.clock = clock;
        this.packLoaded = packLoaded;
        this.classic = classic;
        this.tag = ScreenEntities.tag(core);
        this.hiding = new HandHiding(line -> { try { core.getLogger().warning("[Screens] " + line); } catch (RuntimeException noLog) { } });
        this.hud.onClick(this::onAttackKey);
    }

    // ---- 0.76.0: pointer for clients whose shader pack replaced Core's pointer shader ------------------------------
    private Predicate<Player> pointerFollows = p -> false;
    private Predicate<Player> pointerMirrors = p -> false;
    private Predicate<Player> pointerDetects = p -> false;
    /** 0.88.4: players who get the server-moved pointer for shader packs next to the shader pointer (Core wires it to all). */
    private Predicate<Player> pointerPackPointer = p -> false;

    /** 0.88.4: who gets the second, server-moved pointer for shader packs (null: everyone). */
    public void packPointer(Predicate<Player> wanted) { this.pointerPackPointer = wanted == null ? p -> false : wanted; }
    private java.util.function.Consumer<Player> pointerDetected = p -> { };

    /**
     * 0.76.0: {@code follows}: this player gets a pointer that the server moves with the head (it works without Core's
     * shader, a little behind the mouse). {@code detects}: clicks of this player are watched for the mirrored pointer of
     * a shader pack ({@link ScreenPointerFlip}); when it is noticed the open screen switches at once and
     * {@code detected} runs (save the choice, tell the player).
     */
    public void followPointer(Predicate<Player> follows, Predicate<Player> detects, java.util.function.Consumer<Player> detected) {
        this.pointerFollows = follows == null ? p -> false : follows;
        this.pointerDetects = detects == null ? p -> false : detects;
        this.pointerDetected = detected == null ? p -> { } : detected;
    }

    /**
     * 0.79.0: {@code mirrors}: this player keeps the shader pointer glyph, but clicks and hover are read at the point
     * where the glyph really stands without Core's shader (both directions inverted). Owner wish for shader packs that
     * leave the glyph world-fixed: the server-moved pointer stood still for him.
     */
    public void mirrorPointer(Predicate<Player> mirrors) { this.pointerMirrors = mirrors == null ? p -> false : mirrors; }

    private java.util.function.Consumer<Player> pointerRestored = p -> { };
    private java.util.function.Consumer<Player> firstOpen = p -> { };

    /**
     * 0.88.2 (T-785): runs when a player opens a screen while none is open, after every refusal and before the screen
     * takes the HUD (and holds the chat), so a chat line sent here is shown at once ({@link ScreenFirstHint}).
     */
    public void firstOpen(java.util.function.Consumer<Player> onOpen) { this.firstOpen = onOpen == null ? p -> { } : onOpen; }

    /**
     * 0.88.2: the reverse detection. While a player is mirrored and {@code detects} (from {@link #followPointer}) holds,
     * his clicks are compared the other way round; when they keep missing in the mirrored reading but hit in the normal
     * shader reading (the shader pack was turned off), the open screen goes back to the normal pointer at once and
     * {@code restored} runs (save the choice, tell the player).
     */
    public void restorePointer(java.util.function.Consumer<Player> restored) {
        this.pointerRestored = restored == null ? p -> { } : restored;
    }

    /**
     * 0.88.2: reads the pointer predicates again for the player's open pinned screen (a changed choice applies at once,
     * no reopen); the detection evidence starts over.
     */
    public void refreshPointer(Player player) {
        if (player == null) return;
        Session session = sessions.get(player.getUniqueId());
        if (session != null) session.refreshPointer();
    }

    private static boolean ask(Predicate<Player> rule, Player player) {
        try { return rule.test(player); } catch (RuntimeException | LinkageError failed) { return false; }
    }

    /** 0.74.0: the vanilla HUD off PINNED screens (see {@link ScreenHud}); off until {@link #hideHudWhen}. */
    private final ScreenHud hud = new ScreenHud();

    /**
     * 0.74.0: while a PINNED screen is open, this player's client is told it is a spectator (only the client; the server
     * keeps the real game mode), so it draws no hotbar, hearts, food, XP bar, hand or held item over the screen.
     * {@code enabled} is asked at every open ({@code screens.hide-hud}); {@code serverThread} runs a task on the server thread.
     */
    public void hideHudWhen(java.util.function.BooleanSupplier enabled, java.util.function.Consumer<Runnable> serverThread) {
        hud.use(new ScreenHud.Live(), enabled, serverThread);
    }

    /** Tests: the HUD presentation with a stand-in connection. */
    void useHud(ScreenHud.Client client, java.util.function.BooleanSupplier enabled) { hud.use(client, enabled, Runnable::run); }

    /** True while the client of this player is told it is a spectator for a screen. */
    boolean hudHidden(Player player) { return hud.holds(player); }

    /** The client of a player with a hidden HUD pressed the attack key: a left click on the screen. */
    void onAttackKey(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.interaction == null) return;
        onClick(player, session.interaction, false);
    }

    /** 0.71.1: invisible flag, player weather and held slot changed for PINNED screens, kept once per player. */
    private final HandHiding hiding;

    /**
     * 0.71.1: the rules for players who are invisible without Core: {@code naturallyInvisible} (spectator or an
     * invisibility effect: never reported), {@code repairOnJoin} ({@code screens.repair-invisible-on-join}),
     * {@code admin} (told how to fix it) and how lines reach the player ({@code (player, lang key)}).
     */
    public void invisibleRules(Predicate<Player> naturallyInvisible, java.util.function.BooleanSupplier repairOnJoin,
                               Predicate<Player> admin, java.util.function.BiConsumer<Player, String> notice) {
        hiding.rules(naturallyInvisible, repairOnJoin, admin, notice);
    }

    /** 0.71.1: how the game is made to work out the invisible flag again after Core cleared it (see {@link HandHiding}). */
    public void invisibleEffectRefresh(java.util.function.Consumer<Player> refresh) { hiding.effectRefresh(refresh); }

    /** 0.71.1: a player joined or was online at the start: undoes what Core left after a crash, reports stuck players. */
    public HandHiding.JoinCheck onJoin(Player player) { return hiding.join(player); }

    /**
     * 0.71.1: the same check a moment after a player left spectator mode or lost an invisibility effect: a player whom
     * an older Core left invisible is noticed then (at join the game still explained the invisibility).
     */
    void recheckInvisible(Player player) {
        try {
            laterFor(player, () -> { if (player.isOnline() && !sessions.containsKey(player.getUniqueId())) hiding.join(player); });
        } catch (RuntimeException | LinkageError schedulerGone) { }
    }

    /** 0.71.1: {@code /vadmin visible}: closes the player's screen and clears the invisible flag. True when they were invisible. */
    public boolean makeVisible(Player player) {
        if (sessions.containsKey(player.getUniqueId())) close(player, ScreenInput.Reason.COMMAND);
        return hiding.makeVisible(player);
    }

    /** 0.71.1: a screen cannot stay open into spectator mode (a spectator cannot click it, the game shows them invisible). */
    void onGameMode(Player player, org.bukkit.GameMode next) {
        if (next == org.bukkit.GameMode.SPECTATOR && sessions.containsKey(player.getUniqueId())) close(player, ScreenInput.Reason.COMMAND);
        else if (next != org.bukkit.GameMode.SPECTATOR && player.getGameMode() == org.bukkit.GameMode.SPECTATOR) recheckInvisible(player);
        // 0.74.0: the server's own game mode packet (sent after this event) shows the HUD again: hide it once more after it
        if (next != org.bukkit.GameMode.SPECTATOR && hud.holds(player)) {
            try { laterFor(player, () -> hud.again(player)); } catch (RuntimeException | LinkageError schedulerGone) { }
        }
    }

    /** Configured pinned presentation, including the default before Core starts. */
    public static boolean hideHudEnabled() { return instance == null || instance.hud.enabled(); }

    public static ScreenRuntime get() {
        if (instance == null) throw new IllegalStateException("Vystorm Screens are not running (Core disabled?)");
        return instance;
    }

    public static void install(ScreenRuntime runtime) { instance = runtime; }

    public static void uninstall() {
        if (instance != null) {
            // 0.71.1: plugin disable and server stop run before the players are saved: nobody keeps Core's changes
            try { instance.closeAll(ScreenInput.Reason.PLUGIN); }
            finally { instance.hiding.releaseAll(); instance.hud.releaseAll(List.of()); }
        }
        instance = null;
    }

    // ---- opening ---------------------------------------------------------------------------------------------------

    // ---- history (0.61.0): Back returns to the screen the player came from ---------------------------------------

    /** Widget id of the Back button; Core adds it to a screen that has a parent and handles its clicks. */
    public static final String BACK_ID = "vystorm:back";
    /** A screen closed by code counts as the parent of the next screen when that one opens within this time. */
    static final long LINK_MILLIS = 400;
    static final int MAX_HISTORY = 16;
    /** Height Core adds under a screen for its Back button. */
    static final double BACK_STRIP = 0.07;

    /**
     * Where a screen can be opened again. {@code key} names the place (the same key is the same place, so returning to
     * it by another route shortens the history instead of growing it); {@code button} false keeps Core's Back button
     * off this screen (it has its own back controls) while it can still be a parent.
     */
    public record Origin(String key, java.util.function.Consumer<Player> reopen, boolean button) {
        public Origin {
            java.util.Objects.requireNonNull(key, "key");
            java.util.Objects.requireNonNull(reopen, "reopen");
        }
    }

    private record Pending(Origin origin, long at) {}

    private final Map<UUID, java.util.ArrayDeque<Origin>> history = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Pending> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> backing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Time of each player's last counted left click, across screens. */
    private final Map<UUID, Long> lastLeftClick = new java.util.concurrent.ConcurrentHashMap<>();

    // ---- click guard (0.65.0): a click that closes or replaces a screen must not reach the world ------------------
    //
    // A click is handled when the button goes DOWN. When that click closes the screen, its click box is gone at once
    // while the player still holds the button: the client then aims at the block (or mob) behind and breaks, mines,
    // uses or hits it. So for a short time after such a click the player's actions on the world are cancelled.

    /** The guard lasts this long after the click that closed or replaced the screen (10 ticks: a held click plus the way to the client and back). */
    static final long GUARD_MILLIS = 500;
    /**
     * Every action the guard stops shows that the button is still down and keeps the guard up this much longer. A held
     * button repeats slowly: creative breaks again every 6 ticks (300 ms), a held right button uses every 5 ticks; the
     * time must be clearly longer than that (measured in the client: with 300 ms every third long hold got through) …
     */
    static final long GUARD_EXTEND_MILLIS = 450;
    /** … but never longer than this after the click, so the guard cannot block normal play. */
    static final long GUARD_MAX_MILLIS = 1_500;
    /** When the client reports that the button was let go (mining aborted), the guard ends this soon. */
    static final long GUARD_RELEASE_MILLIS = 60;
    /** A screen that closes within this time after a click on it was closed by that click (handlers that close one tick later). */
    static final long CLICK_CLOSES_MILLIS = 250;

    private record Guard(long start, long until) {}

    private final Map<UUID, Guard> guards = new java.util.concurrent.ConcurrentHashMap<>();
    /** Time of each player's last counted screen click, either button; players inside a click handler right now. */
    private final Map<UUID, Long> lastClick = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> clicking = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** True while the click guard of this player is up. */
    boolean guarded(UUID id) {
        Guard guard = guards.get(id);
        if (guard == null) return false;
        if (clock.getAsLong() <= guard.until()) return true;
        guards.remove(id);
        return false;
    }

    /**
     * Whether an action of this player on the world (break, start mining, use, hit) must be cancelled: while a screen is
     * open (all clicks belong to the screen) and while the click guard is up. {@code buttonDown}: the action shows a
     * pressed button (not a mere arm swing), which keeps the guard up a little longer.
     */
    public boolean stopsWorldAction(Player player, boolean buttonDown) {
        UUID id = player.getUniqueId();
        if (guarded(id)) {
            if (buttonDown) {
                Guard guard = guards.get(id);
                long until = Math.min(guard.start() + GUARD_MAX_MILLIS, clock.getAsLong() + GUARD_EXTEND_MILLIS);
                if (until > guard.until()) guards.put(id, new Guard(guard.start(), until));
            }
            return true;
        }
        return sessions.containsKey(id);
    }

    /** The client let go of the button (it aborted mining): the guard has done its work. */
    public void onButtonReleased(Player player) {
        UUID id = player.getUniqueId();
        Guard guard = guards.get(id);
        if (guard == null) return;
        long soon = clock.getAsLong() + GUARD_RELEASE_MILLIS;
        if (soon < guard.until()) guards.put(id, new Guard(guard.start(), soon));
    }

    /** 0.62.0: screens switched off by the server ({@code screens.enabled}, {@code screens.off}); never blocks by default. */
    private volatile java.util.function.BiPredicate<String, java.util.List<String>> blocked = (owner, keys) -> false;
    /** Keys of the screens asked for since the start (newest last), with their plugin: what {@code screens.off} can name. */
    private final java.util.LinkedHashMap<String, String> seen = new java.util.LinkedHashMap<>();
    static final int MAX_SEEN = 300;
    /** After a switched-off screen its fallback is often a dialog or panel that would open as a screen again: for this long the player's next opens fall back too, down to the native menu. */
    static final long OFF_CHAIN_MILLIS = 250;
    private final Map<UUID, Long> offUntil = new java.util.concurrent.ConcurrentHashMap<>();
    public static final String REFUSED_OFF = "screen.refused.disabled";

    /** Sets the rule that sends a screen to its fallback: {@code (plugin name, keys of the screen) -> switched off}. */
    public void blockWhen(java.util.function.BiPredicate<String, java.util.List<String>> rule) { blocked = rule == null ? (o, k) -> false : rule; }

    /** 0.65.1: refusal key when the player's client has not applied Core's pack; the fallback runs without a chat line. */
    public static final String REFUSED_PACK = "screen.refused.pack";
    private volatile Predicate<Player> packUsable = p -> true;

    /**
     * Sets the rule whether a player's client has Core's pack applied (any version of it). Players without it get the
     * fallback of every screen instead of the screen. Default: always (tests, servers without the pack manager).
     */
    public void requirePack(Predicate<Player> usable) { packUsable = usable == null ? p -> true : usable; }

    private volatile Predicate<Player> mapsDrawable = p -> true;

    /**
     * 0.65.1: whether this player's client draws map widgets of PINNED screens on top of the panel. 26.3 clients draw
     * maps before the see-through panel text, so the panel covers the map and the pointer; there the widget shows its
     * placeholder text and the pointer stays see-through. Default: always.
     */
    /** True for a Bukkit version string of Minecraft 26.3 or newer ("26.3-R0.1-SNAPSHOT", "26.10", "27.1"); false for 1.x, 26.2 and unreadable ones. */
    public static boolean atLeast263(String bukkitVersion) {
        if (bukkitVersion == null) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+)\\.(\\d+)").matcher(bukkitVersion.trim());
        if (!m.find()) return false;
        int major = Integer.parseInt(m.group(1)), minor = Integer.parseInt(m.group(2));
        return major > 26 || major == 26 && minor >= 3;
    }

    public void mapsDrawableFor(Predicate<Player> drawable) { mapsDrawable = drawable == null ? p -> true : drawable; }

    private volatile java.util.function.BooleanSupplier autoMapHoles = () -> false;

    /**
     * 0.74.0 ({@code screens.map-holes}): when true, PINNED screens with a map widget cut the panel background and any
     * fill around their maps for every player whose client cannot draw maps over the panel ({@link #mapsDrawableFor},
     * 26.3), so the maps show there too. Asked when a screen opens. Default: off (tests); the live server reads the config.
     */
    public void autoMapHoles(java.util.function.BooleanSupplier on) { autoMapHoles = on == null ? () -> false : on; }

    private volatile java.util.function.Supplier<String> backgroundDefault = () -> "dark";

    /**
     * {@code screens.background}: what players who chose nothing in the Display settings see behind screens that use the
     * standard backdrop: {@code dark} (the black room, default) or {@code see-through}. Asked when a screen opens.
     */
    public void backgroundDefault(java.util.function.Supplier<String> style) { backgroundDefault = style == null ? () -> "dark" : style; }

    /** The player's background style: his own choice, else the server's {@code screens.background}. */
    ScreenBackground.Style backgroundStyle(Player player) {
        ScreenBackground.Style fallback;
        try { fallback = ScreenBackground.Style.parse(backgroundDefault.get()); } catch (RuntimeException failed) { fallback = ScreenBackground.Style.DARK; }
        return ScreenBackground.style(core, player, fallback);
    }

    ScreenBackground.Look backgroundFor(Player player, ScreenSpec.Backdrop asked) {
        return ScreenBackground.of(asked, backgroundStyle(player), ScreenBackground.level(core, player));
    }

    /** Whether a screen opened now for {@code player} cuts holes for its maps: asked by the paint demo, or automatic on a client that cannot draw maps. */
    boolean holesWanted(Player player) {
        if (holesFor.contains(player.getUniqueId())) return true;
        boolean auto;
        try { auto = autoMapHoles.getAsBoolean(); } catch (RuntimeException failed) { auto = false; }
        if (!auto) return false;
        try { return !mapsDrawable.test(player); } catch (RuntimeException failed) { return false; }
    }

    /** True for refusals that already explain themselves elsewhere and need no chat line (screens off, no pack). */
    public static boolean silentRefusal(String key) { return REFUSED_OFF.equals(key) || REFUSED_PACK.equals(key) || REFUSED_SPECTATOR.equals(key); }

    /**
     * 0.71.1: spectators get the classic menu (chest or dialog) instead of a screen, without a chat line: the server
     * drops a spectator's attack on the screen's click box (ServerGamePacketListenerImpl.handleAttack skips spectators)
     * and the client turns a left click on an entity into "spectate it", so a screen cannot be clicked; chest clicks
     * and dialog buttons do reach plugins (see ManagedGuiRegistry.click).
     */
    public static final String REFUSED_SPECTATOR = "screen.refused.spectator";

    /** Screen keys seen since the start, mapped to the owning plugin's name. */
    public Map<String, String> seen() { synchronized (seen) { return new java.util.LinkedHashMap<>(seen); } }

    /** The names a screen answers to in {@code screens.off}: its id, the id's group ({@code panel}, {@code inventory}), the id without the group and its history key. */
    static java.util.List<String> keysOf(ScreenSpec spec, Origin origin) {
        java.util.List<String> keys = new java.util.ArrayList<>();
        if (spec.id() != null) {
            keys.add(spec.id());
            int colon = spec.id().indexOf(':');
            if (colon > 0 && !spec.id().startsWith("vystorm_core:")) {
                keys.add(spec.id().substring(0, colon));
                // the name without its group too: "vystorm_core:menu" also switches off the panel of that name, "mobs-spawn" works alone
                String rest = spec.id().substring(colon + 1);
                if (!rest.isEmpty() && !keys.contains(rest)) keys.add(rest);
                // and the bare name of a plugin's panel: "panel:vystormmobs:mobs-spawn" answers to "mobs-spawn"
                String name = rest.substring(rest.lastIndexOf(':') + 1);
                if (!name.isEmpty() && !keys.contains(name)) keys.add(name);
            }
        }
        if (origin != null && origin.key() != null && !keys.contains(origin.key())) keys.add(origin.key());
        return keys;
    }

    /** True when {@code entries} (config list) names the plugin or one of the keys; case does not matter, an entry also matches every key that continues it after a colon ({@code panel} matches {@code panel:shop}). */
    public static boolean listed(java.util.List<String> entries, String owner, java.util.List<String> keys) {
        for (String raw : entries) {
            if (raw == null) continue;
            String entry = raw.trim();
            if (entry.isEmpty()) continue;
            if (entry.equalsIgnoreCase(owner)) return true;
            for (String key : keys) {
                if (key.equalsIgnoreCase(entry)) return true;
                if (key.length() > entry.length() && key.regionMatches(true, 0, entry, 0, entry.length())
                        && key.charAt(entry.length()) == ':') return true;
            }
        }
        return false;
    }

    /**
     * 0.71.0: forgets the player's screen history and the link to a screen that just closed, so the next screen gets
     * no Core Back button (Core's picker brings the player back itself). Server thread.
     */
    public void forgetHistory(Player player) {
        UUID id = player.getUniqueId();
        pending.remove(id);
        history.remove(id);
    }

    /** True when Back would lead somewhere for this player. */
    public boolean hasBack(Player player) {
        java.util.ArrayDeque<Origin> stack = history.get(player.getUniqueId());
        return stack != null && !stack.isEmpty();
    }

    /** Closes the open screen and opens the one the player came from; false when there is none. */
    public boolean back(Player player) {
        UUID id = player.getUniqueId();
        java.util.ArrayDeque<Origin> stack = history.get(id);
        if (stack == null || stack.isEmpty()) return false;
        Origin target = stack.pop();
        backing.add(id);
        try {
            close(player, ScreenInput.Reason.PLUGIN);
            pending.remove(id);
            target.reopen().accept(player);
        } catch (RuntimeException failure) {
            core.getLogger().warning("[Screens] Back to " + target.key() + " failed: " + failure);
        } finally {
            backing.remove(id);
        }
        return true;
    }

    /** Works out the new screen's parents: the screen closed just before it, unless the player is going back. */
    private void link(UUID id, Origin origin) {
        java.util.ArrayDeque<Origin> stack = history.computeIfAbsent(id, k -> new java.util.ArrayDeque<>());
        Pending before = pending.remove(id);
        if (!backing.contains(id)) {
            if (before == null || clock.getAsLong() - before.at() > LINK_MILLIS) stack.clear();
            else if (before.origin() != null) stack.push(before.origin());
        }
        if (origin != null) {
            // back at a place that is already in the history: forget it and everything opened after it
            int index = 0, found = -1;
            for (Origin entry : stack) { if (entry.key().equals(origin.key())) found = index; index++; }
            for (int i = 0; i <= found; i++) stack.pop();
        }
        while (stack.size() > MAX_HISTORY) stack.removeLast();
    }

    public ScreenOpenResult open(Plugin owner, Player player, ScreenSpec spec) { return open(owner, player, spec, null); }

    /** {@link #open(Plugin, Player, ScreenSpec)} for a screen that can be returned to with Back ({@code origin}, or null). */
    public ScreenOpenResult open(Plugin owner, Player player, ScreenSpec spec, Origin origin) { return open(owner, player, spec, origin, true); }

    /**
     * 0.71.1: {@code tellRefusal} false for a screen that only mirrors a menu the player already sees (a plugin's
     * chest shown as a screen): when it is refused the chest simply stays, so there is nothing to explain.
     */
    public ScreenOpenResult open(Plugin owner, Player player, ScreenSpec spec, Origin origin, boolean tellRefusal) {
        // 0.74.0: a screen that replaces a PINNED one takes its hidden HUD over (no HUD flash between the two); when the
        // new one does not hide it (refused, FLOATING), the HUD comes back at the end of this call
        Object bridge = null;
        if (sessions.containsKey(player.getUniqueId()) && hud.holds(player)) { bridge = new Object(); hud.handOver(player, bridge); }
        try { return openReplacing(owner, player, spec, origin, tellRefusal); }
        finally { if (bridge != null) hud.show(player, bridge); }
    }

    /** Players whose open screen is closing right now because another one takes its place. */
    private final Set<UUID> replacing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 0.85.3: true inside the {@code Closed} input of a screen that another screen replaces (do not open the old one again). */
    public boolean replacing(Player player) { return replacing.contains(player.getUniqueId()); }

    /**
     * 0.88.1: what a replaced PINNED screen leaves for the screen that takes its place (black room, blocks shown as
     * air, hidden entities, drawn displays). The next screen keeps what it can use and removes the rest once it is
     * drawn; when no screen follows, {@link #openReplacing} releases it at once.
     */
    final class Carry {
        BlackRoom room;
        Location roomEye;
        final List<Location> hidden = new java.util.ArrayList<>();
        NearbyEntityHiding nearby;
        final List<Entity> entities = new java.util.ArrayList<>();

        /** 0.88.2: the drawing turns invisible on the viewer's next client tick (with the next screen's first frame); removed in {@link #release}. */
        void hideDrawing(Player viewer) {
            if (entities.isEmpty()) return;
            try { ScreenRuntime.this.entities.hide(viewer, List.copyOf(entities)); }
            catch (RuntimeException | LinkageError failure) { }   // it still goes with release, one tick later
        }

        /** Gives the world back to {@code viewer}, except blocks in {@code keep} (still hidden by the next screen). */
        void release(Player viewer, java.util.Collection<Location> keep) {
            try { hud.show(viewer, this); } catch (RuntimeException | LinkageError gone) { }
            // what the screen open now shows in place of the world stays: its black room and the blocks it hides. Taken at
            // release time: a screen opened after this one was handed over (not through openReplacing) builds its room
            // before the leftovers go, and restoring the overlap punched holes into that room (proof run 2026-12-16)
            keep = stillShown(viewer, keep);
            if (room != null) {
                try { room.close(viewer, keep); } catch (RuntimeException | LinkageError failure) { core.getLogger().warning("[Screens] Restoring backdrop for " + viewer.getName() + " failed: " + failure); }
                room = null;
            }
            if (viewer.isOnline()) for (Location at : hidden) {
                if (keep.contains(at)) continue;
                try { viewer.sendBlockChange(at, at.getBlock().getBlockData()); } catch (RuntimeException | LinkageError gone) { }
            }
            hidden.clear();
            for (Entity e : entities) {
                try { ScreenRuntime.this.entities.remove(e); } catch (RuntimeException | LinkageError gone) { }
            }
            entities.clear();
            if (nearby != null) {
                try { nearby.showAll(viewer); } catch (RuntimeException | LinkageError gone) { }
                nearby = null;
            }
        }
    }

    /** {@code keep} plus every cell the viewer's open screen shows in place of the world (its black room, hidden blocks). */
    private java.util.Set<Location> stillShown(Player viewer, java.util.Collection<Location> keep) {
        java.util.Set<Location> cells = new java.util.HashSet<>(keep);
        Session now = sessions.get(viewer.getUniqueId());
        if (now != null) {
            cells.addAll(now.hidden);
            BlackRoom room = now.blackRoom;
            if (room != null) cells.addAll(room.cells());
        }
        return cells;
    }

    /** 0.88.1: replaced screens' leftovers by player, taken by the next screen in {@link #openReplacing}. */
    private final Map<UUID, Carry> carries = new java.util.concurrent.ConcurrentHashMap<>();

    static boolean sameBlock(Location a, Location b) {
        return a != null && b != null && a.getWorld() != null && a.getWorld().equals(b.getWorld())
                && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY() && a.getBlockZ() == b.getBlockZ();
    }

    private ScreenOpenResult openReplacing(Plugin owner, Player player, ScreenSpec spec, Origin origin, boolean tellRefusal) {
        UUID id = player.getUniqueId();
        try { return openReplacing0(owner, player, spec, origin, tellRefusal); }
        finally {
            // no screen took the leftovers over (refused, fallback, failed build): the world comes back now
            Carry left = carries.remove(id);
            if (left != null) left.release(player, List.of());
        }
    }

    private ScreenOpenResult openReplacing0(Plugin owner, Player player, ScreenSpec spec, Origin origin, boolean tellRefusal) {
        // 0.60.0: a new screen replaces the one that is open (like opening another inventory). Before, the open
        // screen made every further open fall back to the classic menu without a word ("/vmenu opens the wrong menu").
        Session old = sessions.get(player.getUniqueId());
        if (old != null) {
            UUID id = player.getUniqueId();
            old.handOver = true;   // 0.88.1: its drawing stays until the new screen is drawn
            boolean first = replacing.add(id);
            try { close(player, ScreenInput.Reason.PLUGIN); }
            finally { if (first) replacing.remove(id); }
        }
        // 0.62.0: the server can switch screens off, all of them or single ones; the fallback (dialog, chest) shows then
        java.util.List<String> keys = keysOf(spec, origin);
        String ownerName = owner == null ? "" : owner.getName();
        synchronized (seen) {
            for (String key : keys) { seen.remove(key); seen.put(key, ownerName); }
            while (seen.size() > MAX_SEEN) seen.remove(seen.keySet().iterator().next());
        }
        long now = clock.getAsLong();
        Long chain = offUntil.get(player.getUniqueId());
        boolean off = chain != null && now <= chain;
        if (!off) {
            offUntil.remove(player.getUniqueId());
            try { off = blocked.test(ownerName, keys); } catch (RuntimeException ruleFailed) { off = false; }
        }
        if (off) {
            offUntil.put(player.getUniqueId(), now + OFF_CHAIN_MILLIS);
            runFallback(spec, player);
            return ScreenOpenResult.refused(REFUSED_OFF);
        }
        String refused = refusal(player);
        if (refused != null) {
            // 0.71.1: the player always learns why (one line, not more often than every few seconds)
            if (tellRefusal) tellRefusal(player, refused);
            runFallback(spec, player);
            return ScreenOpenResult.refused(refused);
        }
        // 0.65.1: every screen draws with the pack's font; without the pack (declined, failed, not sent) it is broken
        // boxes in the world, so the player gets the classic menu (chest, dialog) instead
        if (!usablePack(player)) {
            runFallback(spec, player);
            return ScreenOpenResult.refused(REFUSED_PACK);
        }
        link(player.getUniqueId(), origin);
        ScreenSpec.Mode mode = spec.preferred();
        if (mode == ScreenSpec.Mode.AUTO || mode == ScreenSpec.Mode.PINNED)
            mode = packLoaded.test(player) && !classic.test(player) ? ScreenSpec.Mode.PINNED : ScreenSpec.Mode.FLOATING;
        if (old == null) { try { firstOpen.accept(player); } catch (RuntimeException | LinkageError failed) { } }
        Session session = new Session(owner, player, spec, mode, origin);
        session.carry = carries.remove(player.getUniqueId());
        sessions.put(player.getUniqueId(), session);
        try {
            session.build();
        } catch (RuntimeException failure) {
            session.teardown(false);
            sessions.remove(player.getUniqueId());
            if (tellRefusal) tellRefusal(player, "screen.refused.unsupported");
            runFallback(spec, player);
            return ScreenOpenResult.refused("screen.refused.unsupported");
        }
        return ScreenOpenResult.opened(mode);
    }

    boolean classic(Player player) { return classic.test(player); }

    boolean usablePack(Player player) {
        try { return packUsable.test(player); } catch (RuntimeException failed) { return true; }
    }

    /** Lang key why this player may not open a screen now, or null. */
    String refusal(Player player) {
        if (sessions.containsKey(player.getUniqueId())) return "screen.refused.busy";
        // 0.71.1: a dead player sees the death screen; a spectator cannot click a screen (REFUSED_SPECTATOR): both got
        // a screen nobody could use. Spectators now get the classic menu silently, dead players are told why
        if (player.isDead()) return "screen.refused.dead";
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return REFUSED_SPECTATOR;
        if (player.isInsideVehicle()) return "screen.refused.riding";
        if (player.isGliding()) return "screen.refused.gliding";
        if (player.getFallDistance() > 1 && !((Entity) player).isOnGround()) return "screen.refused.falling";
        Material at = player.getLocation().getBlock().getType();
        if (player.isInWater() || at == Material.LAVA || at == Material.WATER) return "screen.refused.liquid";
        Long hit = lastDamage.get(player.getUniqueId());
        if (hit != null && clock.getAsLong() - hit < COMBAT_MILLIS) return "screen.refused.combat";
        return null;
    }

    /** 0.71.1: a player hears about refused screens at most once in this time (any reason). */
    static final long REFUSAL_REPEAT_MILLIS = 5_000;
    private final Map<UUID, Long> lastRefusalNotice = new java.util.concurrent.ConcurrentHashMap<>();
    /** How a refusal line reaches the player ({@code (player, lang key)}); Core sends it to chat, tests record it. */
    private volatile java.util.function.BiConsumer<Player, String> refusalNotice = (p, key) -> { };

    /** Sets how refusal lines reach players (null = nobody is told). */
    public void noticeRefusals(java.util.function.BiConsumer<Player, String> notice) { refusalNotice = notice == null ? (p, key) -> { } : notice; }

    /**
     * 0.71.1: tells the player why a screen did not open, unless the refusal explains itself ({@link #silentRefusal})
     * or the player heard a refusal less than {@link #REFUSAL_REPEAT_MILLIS} ago. True when the line was sent. Callers
     * that report a refused open themselves use this too, so the player never gets the same reason twice. Server thread.
     */
    public boolean tellRefusal(Player player, String key) {
        if (player == null || key == null || silentRefusal(key)) return false;
        long now = clock.getAsLong();
        Long last = lastRefusalNotice.get(player.getUniqueId());
        if (last != null && now - last < REFUSAL_REPEAT_MILLIS) return false;
        lastRefusalNotice.put(player.getUniqueId(), now);
        try { refusalNotice.accept(player, key); } catch (RuntimeException | LinkageError noChat) { }
        return true;
    }

    private static void runFallback(ScreenSpec spec, Player player) {
        try { spec.fallback().accept(player); } catch (RuntimeException ignored) { }
    }

    public Optional<ScreenSession> session(Player player) { return Optional.ofNullable(sessions.get(player.getUniqueId())); }

    /** A real container is already being replaced. A return teleport here would close its successor. */
    void closeRemovedContainer(Player player, ScreenSession expected) {
        if (sessions.get(player.getUniqueId()) == expected) close(player,ScreenInput.Reason.PLUGIN,false);
    }

    public void close(Player player, ScreenInput.Reason reason) {
        close(player,reason,reason != ScreenInput.Reason.QUIT && reason != ScreenInput.Reason.DEATH);
    }

    private void close(Player player, ScreenInput.Reason reason, boolean returnPlayer) {
        UUID id = player.getUniqueId();
        Session session = sessions.remove(id);
        // 0.91.0 review fix: combat time and the off chain end with the quit (they grew for every player before)
        if (reason == ScreenInput.Reason.QUIT) { lastRefusalNotice.remove(id); lastDamage.remove(id); offUntil.remove(id); }
        if (session == null) {
            if (reason == ScreenInput.Reason.QUIT) { lastLeftClick.remove(id); lastClick.remove(id); guards.remove(id); hiding.release(player); hud.release(player); }
            return;
        }
        try {
            // closed by code: the next screen (if one follows at once) gets this one as its parent; closed by the
            // player, damage, teleport and so on: the whole history ends
            if (reason == ScreenInput.Reason.PLUGIN) pending.put(id, new Pending(session.origin, clock.getAsLong()));
            else { pending.remove(id); history.remove(id); }
            // 0.65.0: closed by a click (inside its handler or right after it): the button is probably still down
            long now = clock.getAsLong();
            Long clicked = lastClick.get(id);
            if (clicking.contains(id) || (clicked != null && now - clicked <= CLICK_CLOSES_MILLIS)) guards.put(id, new Guard(now, now + GUARD_MILLIS));
            if (reason == ScreenInput.Reason.QUIT) { lastLeftClick.remove(id); lastClick.remove(id); guards.remove(id); }
        } finally {
            // 0.88.1: closed by code, menus usually open the next screen at once (a tile, Back, Search): the drawing stays
            // for that screen; when none follows, it goes a moment later (releaseLeftovers)
            if (reason == ScreenInput.Reason.PLUGIN && returnPlayer) session.handOver = true;
            session.finish(reason,returnPlayer);
            if (session.handOver && !replacing.contains(id)) {
                Carry left = carries.get(id);
                if (left != null) {
                    try { laterFor(player, () -> { if (carries.remove(id, left)) left.release(player, List.of()); }); }
                    catch (RuntimeException schedulerGone) { if (carries.remove(id, left)) left.release(player, List.of()); }
                }
            }
            // 0.71.1: quit and kick run before the player file is saved: Core's changes must not be saved with it
            if (reason == ScreenInput.Reason.QUIT) hiding.release(player);
        }
    }

    /** Adds Core's Back button (a strip at the bottom, left) when the player came from another screen and the layout has none. */
    private ScreenLayout withBack(Player player, Origin origin, ScreenLayout layout) {
        if ((origin != null && !origin.button()) || !hasBack(player)) return layout;
        for (ScreenWidget widget : layout.widgets()) if (BACK_ID.equals(widget.id())) return layout;
        List<ScreenWidget> widgets = new java.util.ArrayList<>(layout.widgets());
        Object label;
        try { label = Vystorm.vystorm_core.lang.Localization.get().core().component(player, "menu.back"); }
        catch (RuntimeException | LinkageError noLang) { label = "← Back"; }
        // 0.87.0: a Close button in the screen's header (panels, chest mirrors) becomes Back in its place; the strip under
        // the screen sat in the bottom-left corner over the footer with text the size of its box
        int close = headerClose(layout);
        if (close >= 0) {
            ScreenWidget w = widgets.get(close);
            widgets.set(close, new ScreenWidget(BACK_ID, w.kind(), w.u(), w.v(), w.width(), w.height(), label, true, w.icon(),
                    w.textHeight(), w.fill(), w.align(), w.selected(), w.highlight()));
            return new ScreenLayout(layout.width(), layout.height(), widgets);
        }
        // its own strip under the screen's content, so it never covers a hint line or footer buttons
        widgets.add(ScreenWidget.button(BACK_ID, 0.03, layout.height() + 0.006, 0.24, 0.056, label).withTextHeight(BACK_TEXT));
        return new ScreenLayout(layout.width(), layout.height() + BACK_STRIP, widgets);
    }

    /** Line height of the Back strip's label: the small text of panel footers, not the whole strip. */
    static final double BACK_TEXT = 0.034;

    /** Index of a clickable "close" button in the top fifth of the layout (its header), or -1. */
    static int headerClose(ScreenLayout layout) {
        List<ScreenWidget> widgets = layout.widgets();
        for (int i = 0; i < widgets.size(); i++) {
            ScreenWidget w = widgets.get(i);
            if (CLOSE_ID.equals(w.id()) && w.kind() == ScreenWidget.Kind.BUTTON && w.clickable() && w.v() + w.height() <= layout.height() * 0.2) return i;
        }
        return -1;
    }

    /** The id screens give their Close button (panels, chest mirrors, hub). */
    static final String CLOSE_ID = "close";

    public void closeAll(ScreenInput.Reason reason) {
        for (Session session : List.copyOf(sessions.values())) {
            try { close(session.player, reason); }
            catch (RuntimeException | LinkageError failure) { core.getLogger().warning("[Screens] Closing the screen of " + session.player.getName() + " failed: " + failure); }
        }
    }

    /** A plugin was disabled: close the screens it opened. */
    public void release(Plugin owner) {
        for (Session session : List.copyOf(sessions.values())) if (session.owner.equals(owner)) close(session.player, ScreenInput.Reason.PLUGIN);
    }

    // ---- events (called by ScreenListener) -------------------------------------------------------------------------

    void onDamage(Player player) {
        lastDamage.put(player.getUniqueId(), clock.getAsLong());
        close(player, ScreenInput.Reason.DAMAGE);
    }

    /**
     * 0.77.0: called once per tick by its own timer (not the tick queue: a delay-0 task scheduled from a running task
     * runs again in the same heartbeat). A screen parks the player on a client-side display, and those rotation
     * packets raise no PlayerMoveEvent, so without this the highlight, hint line and carried item only moved on clicks.
     */
    public void followRotations() {
        if (sessions.isEmpty()) return;
        PlayerTasks own = playerTasks;
        for (Session session : List.copyOf(sessions.values())) {
            if (!session.open || !session.built) continue;
            if (own == null) { followOne(session); continue; }
            // Folia: this timer runs on the global region thread; the rotation is read on the player's own thread
            if (session.followQueued) continue;
            session.followQueued = true;
            try {
                own.run(session.player, 0L, () -> {
                    session.followQueued = false;
                    if (session.open && session.built) followOne(session);
                });
            } catch (RuntimeException schedulerGone) { session.followQueued = false; }
        }
    }

    private void followOne(Session session) {
        if (session.nearby.due()) session.hideNearEntities();
        BlackRoom room = session.blackRoom;
        if (room != null) {
            try { room.tick(session.player); }
            catch (RuntimeException | LinkageError failure) { }
        }
        Location at = session.player.getLocation();
        if (at.getYaw() == session.followYaw && at.getPitch() == session.followPitch) return;
        session.followYaw = at.getYaw();
        session.followPitch = at.getPitch();
        onRotate(session.player, session.followYaw, session.followPitch);
    }

    void onRotate(Player player, float yaw, float pitch) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) return;
        session.hover(yaw, pitch);
        if (!session.pointerWidgets.isEmpty()) session.samplePointer(yaw, pitch);
    }

    /** True when the clicked entity belongs to this player's screen (the event should then be cancelled). */
    boolean onClick(Player player, Entity clicked, boolean right) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || clicked == null || session.interaction == null || !session.interaction.getUniqueId().equals(clicked.getUniqueId())) return false;
        // 0.65.0: the click box is there before the screen is drawn; nothing can be clicked on a screen nobody sees yet
        if (!session.built) return true;
        // a right button that is still down from the click that led here repeats "use" several times a second
        if (right && stopsHeldRight(player.getUniqueId())) return true;
        // screen canvas: the first use of a hold is "down", released after a pause without repeats (Session.onTick)
        ScreenPress press = right ? session.press : null;   // a handler may switch it off while it runs
        if (press != null) {
            long now = clock.getAsLong();
            if (press.released(now)) session.deliver(new ScreenInput.Press(true, false));
            if (press.use(now) && session.press == press) session.deliver(new ScreenInput.Press(true, true));
            if (!session.open) return true;
            wantTick(session);
        }
        session.click(right);
        return true;
    }

    private boolean stopsHeldRight(UUID id) {
        if (!guarded(id)) return false;
        Guard guard = guards.get(id);
        long until = Math.min(guard.start() + GUARD_MAX_MILLIS, clock.getAsLong() + GUARD_EXTEND_MILLIS);
        if (until > guard.until()) guards.put(id, new Guard(guard.start(), until));
        return true;
    }

    /**
     * Arm swing while a screen is open counts as a left click unless it directly follows a right click. Not while the
     * screen is still being built or the click guard is up: then the swing comes from the button of the click that
     * led here, held down on the block behind the new screen (0.65.0). A new click on the screen itself is an attack
     * on its click box and counts at once.
     */
    void onSwing(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || !session.built || guarded(player.getUniqueId())) return;
        if (clock.getAsLong() - session.lastRight > 80) session.click(false);
    }

    // ---- mouse wheel (0.66.2: real notch count, one Scroll per tick) ---------------------------------------------

    /** Most wheel notches one Scroll carries; one hotbar change can say at most 4 (nine slots, either way). */
    static final int MAX_WHEEL_STEPS = 4;
    /** Runs a task at the start of the next server tick; null delivers every wheel notch at once (tests, before 0.66.2). */
    private java.util.function.Consumer<Runnable> nextTick;

    /** Adds up the wheel notches of one tick and delivers them as one {@link ScreenInput.Scroll} on the next tick. */
    public void coalesceWheel(java.util.function.Consumer<Runnable> nextTick) { this.nextTick = nextTick; }

    /**
     * A hotbar change while a screen is open ({@code serverSlot} stays put: the change is cancelled and the client is
     * set back to it one round trip later). The notches are counted from the client's last report where the set-back
     * cannot have arrived yet, else from the server slot (see {@link #wheelSteps}).
     */
    void onWheel(Player player, int serverSlot, int newSlot) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) return;
        int steps = wheelSteps(serverSlot, newSlot, session.lastWheelSlot);
        session.lastWheelSlot = newSlot;
        onScroll(player, steps);
    }

    /**
     * Wheel notches in one hotbar change. The client sends its slot once per client tick, so a fast spin arrives as a
     * jump of several slots. Before the set-back reaches the client it counts on from its own last slot
     * ({@code lastReported}), afterwards from {@code serverSlot}; the server cannot tell which, so: the smaller count of
     * the two when both point the same way (never more notches than turned), the server-slot count when they disagree
     * or the client is still on its last slot (it was set back), and none when the client reports the server slot (its
     * answer to the set-back). {@code lastReported} -1: no report yet. Positive: towards higher slots (wheel down).
     */
    static int wheelSteps(int serverSlot, int newSlot, int lastReported) {
        int fromServer = wrapSlots(newSlot - serverSlot);
        if (fromServer == 0 || lastReported < 0) return fromServer;
        int fromLast = wrapSlots(newSlot - lastReported);
        if (fromLast == 0 || Integer.signum(fromLast) != Integer.signum(fromServer)) return fromServer;
        return Integer.signum(fromServer) * Math.min(Math.abs(fromServer), Math.abs(fromLast));
    }

    private static int wrapSlots(int delta) {
        if (delta > 4) delta -= 9;
        if (delta < -4) delta += 9;
        return delta;
    }

    void onScroll(Player player, int delta) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || delta == 0) return;
        if (nextTick == null) { session.deliver(new ScreenInput.Scroll(delta)); return; }
        session.pendingScroll = Math.max(-MAX_WHEEL_STEPS, Math.min(MAX_WHEEL_STEPS, session.pendingScroll + delta));
        if (session.scrollQueued) return;
        session.scrollQueued = true;
        Runnable flush = () -> {
            session.scrollQueued = false;
            int steps = session.pendingScroll;
            session.pendingScroll = 0;
            if (steps != 0 && session.open && sessions.get(player.getUniqueId()) == session) session.deliver(new ScreenInput.Scroll(steps));
        };
        try {
            PlayerTasks own = playerTasks;
            if (own != null) own.run(player, 0L, flush);   // Folia: on the player's thread
            else nextTick.accept(flush);
        }
        catch (RuntimeException schedulerGone) { flush.run(); }
    }

    // ---- screen canvas: work of the next ticks (map patches, pointer samples, press release) ----------------------

    /** Server ticks seen by {@link #tick} (pointer samples are limited to one per tick). */
    private long ticks;
    private boolean tickQueued;
    private int mapBudget = Vystorm.vystorm_core.screen.Screens.MAP_BYTES_PER_TICK;

    /** Map bytes per viewer and tick for {@code setMap} updates (tests). */
    void mapBudget(int bytes) { mapBudget = Math.max(1, bytes); }

    /**
     * C0 experiment (26.3 clients): players whose next screens show map widgets even where {@link #mapsDrawableFor}
     * says no, with the panel background cut around the maps ({@link PanelHoles}), no box behind the maps, a
     * depth-tested backdrop and a see-through pointer. Only {@code /screen demo paint holes} sets it.
     */
    private final Set<UUID> holesFor = java.util.concurrent.ConcurrentHashMap.newKeySet();

    void mapHoles(Player player, boolean on) { if (on) holesFor.add(player.getUniqueId()); else holesFor.remove(player.getUniqueId()); }

    /**
     * Asks for one {@link #tick} at the start of the next server tick (through the scheduler given to
     * {@link #coalesceWheel}); nothing is scheduled while no screen needs it, so screens that use none of this pay
     * nothing. Without a scheduler (tests) map patches go out at once and only rotation events sample the pointer.
     */
    private void wantTick() { wantTick(null); }

    /**
     * Folia: the canvas tick of one screen runs on its player's thread, one task per screen and tick (the shared tick
     * below would touch every player from one thread). Elsewhere the shared tick as before.
     */
    private void wantTick(Session session) {
        PlayerTasks own = playerTasks;
        if (own != null && nextTick != null && session != null) {
            if (session.tickQueued) return;
            session.tickQueued = true;
            try { own.run(session.player, 0L, () -> tickOne(session)); }
            catch (RuntimeException schedulerGone) { session.tickQueued = false; }
            return;
        }
        if (tickQueued || nextTick == null) return;
        tickQueued = true;
        try { nextTick.accept(this::tick); }
        catch (RuntimeException schedulerGone) { tickQueued = false; }
    }

    /** Folia: one canvas tick of one screen, on its player's thread. */
    private void tickOne(Session session) {
        session.tickQueued = false;
        session.ownTicks++;
        if (!session.open) return;
        try { session.onTick(); }
        catch (RuntimeException | LinkageError failure) {
            core.getLogger().warning("[Screens] Tick of " + session.spec.id() + " for " + session.player.getName() + " failed: " + failure);
        }
        if (session.open && session.needsTick()) wantTick(session);
    }

    /** One server tick of canvas work for every open screen that needs it; asks for the next one while any does. */
    void tick() {
        tickQueued = false;
        ticks++;
        boolean again = false;
        for (Session session : List.copyOf(sessions.values())) {
            if (!session.open) continue;
            try { session.onTick(); }
            catch (RuntimeException | LinkageError failure) {
                core.getLogger().warning("[Screens] Tick of " + session.spec.id() + " for " + session.player.getName() + " failed: " + failure);
            }
            again |= session.open && session.needsTick();
        }
        if (again) wantTick();
    }

    /** Sneak: closes unless the screen claims SNEAK. Returns true when a screen handled it. */
    boolean onSneak(Player player, boolean pressed) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) return false;
        if (session.spec.claimedKeys().contains(ScreenInput.Key.SNEAK)) session.deliver(new ScreenInput.KeyInput(ScreenInput.Key.SNEAK, pressed));
        else if (pressed) close(player, ScreenInput.Reason.PLAYER);
        return true;
    }

    void onKey(Player player, ScreenInput.Key key, boolean pressed) {
        Session session = sessions.get(player.getUniqueId());
        if (session != null && key != ScreenInput.Key.SNEAK && session.spec.claimedKeys().contains(key)) session.deliver(new ScreenInput.KeyInput(key, pressed));
    }

    /** True when this player is mounted by an open screen and must not dismount. */
    boolean holdsMount(Player player, Entity vehicle) {
        Session session = sessions.get(player.getUniqueId());
        return session != null && !session.closing && session.mount != null && vehicle != null && session.mount.getUniqueId().equals(vehicle.getUniqueId());
    }

    boolean hasSession(Player player) { return sessions.containsKey(player.getUniqueId()); }
    /** The layout as drawn (with Core's Back button when there is one); null without a screen. */
    ScreenLayout layoutOf(Player player) { Session session = sessions.get(player.getUniqueId()); return session == null ? null : session.layout; }

    /** Removes tagged screen entities that belong to no open session (crash leftovers). */
    public int sweep(Iterable<? extends Entity> loaded) {
        Set<UUID> live = new HashSet<>();
        for (Session session : sessions.values()) session.collect(live);
        int removed = 0;
        for (Entity entity : loaded) {
            if (!entity.getPersistentDataContainer().has(tag, PersistentDataType.BYTE) || live.contains(entity.getUniqueId())) continue;
            entities.remove(entity);
            removed++;
        }
        return removed;
    }

    // ---- session ---------------------------------------------------------------------------------------------------

    final class Session implements ScreenSession {
        final Plugin owner;
        final Player player;
        final ScreenSpec spec;
        final ScreenSpec.Mode mode;
        final Location saved;
        /** Camera position; measured again after mounting (sitting changes the eye height). */
        Location eye;
        /** Blocks shown as air to the viewer while an opaque backdrop is open (restored on close). */
        final List<Location> hidden = new java.util.ArrayList<>();
        BlackRoom blackRoom;
        /** 0.88.1: entities near the viewer hidden from them while this PINNED screen is open (name tags shone through). */
        final NearbyEntityHiding nearby = new NearbyEntityHiding(core, tag);
        /** 0.88.1: true when another screen replaces this one (it hands its drawing over), and what the screen before left. */
        boolean handOver;
        Carry carry;
        /**
         * The backdrop this player gets (his Display choice for the standard backdrop) and the factor for the PINNED distance:
         * below 1 in the dark room and when see-through, where the screen is drawn nearer and smaller, so it looks the same.
         */
        final ScreenBackground.Look look;
        double near = 1.0;
        /**
         * 0.88.4: PINNED panels larger than the player's view (Display: field of view and aspect) are drawn smaller by this
         * factor, around the panel centre, at the same distance; clicks are read back by the same factor. With a field of
         * view wider than 70 degrees the factor grows the panel so it keeps its size on the screen (ScreenGeometry.viewFit).
         * Text sizes are chosen for the pixels the player really sees (pixelStep is divided by it). Fixed-size screens (Display, the demos, guides) and the minimum sizes of panel
         * layouts ran out of the view at a narrow field of view (GUI matrix 2026-12-17: Display at FOV 30 by 280 px at 720p).
         */
        double fit = 1.0;
        final float anchorYaw, anchorPitch;
        final Map<String, ScreenWidget> widgets = new LinkedHashMap<>();
        final Map<String, TextDisplay> displays = new LinkedHashMap<>();
        final Map<String, Display> icons = new LinkedHashMap<>();
        /** Boxes behind widgets (buttons, inputs, filled labels, FILL rectangles), keyed by widget id. */
        final Map<String, TextDisplay> boxes = new LinkedHashMap<>();
        /** Shown map widgets (PINNED with frames) and the last pixels of every map widget, keyed by widget id. */
        final Map<String, ScreenMapFrames.Handle> mapFrames = new LinkedHashMap<>();
        final Map<String, byte[]> mapPixels = new HashMap<>();
        /** Screen canvas: changed-rectangle senders of the shown maps, and map bytes sent to this viewer this tick. */
        final Map<String, ScreenMapSender> senders = new LinkedHashMap<>();
        long mapSpent;
        int senderCursor;
        /** Screen canvas: widgets that asked for pointer samples, their rate limit, the right-button hold (null: not asked). */
        final Set<String> pointerWidgets = new HashSet<>();
        final ScreenPointerGate pointerGate = new ScreenPointerGate();
        ScreenPress press;
        /** Current widgets' layout; starts as the spec's layout and changes with {@link #setLayout}. */
        ScreenLayout layout;
        Entity mount;
        Interaction interaction;
        TextDisplay pointer, background, backdrop;
        String hovered;
        double pixelStep;
        boolean terminal;
        boolean hub, equipmentSidebar;
        double lastU, lastV;
        /** 0.76.0: the pointer is a screen-fixed display the server moves (no shader needed); the detector of misses. */
        boolean follow;
        /**
         * 0.88.4: the server-moved pointer for shader packs (colour {@link ScreenShader#PACK_POINTER_RGB}), next to the shader
         * pointer. Core's shader hides it; a shader pack that replaces Core's shader hides the nearly transparent shader
         * pointer instead and draws this one at the click point. Null with {@link #follow} or without a pointer.
         */
        TextDisplay packPointer;
        /** 0.79.0: read the pointer at its unshaded (mirrored) position. */
        boolean mirrored;
        final ScreenPointerFlip flip = new ScreenPointerFlip();
        long lastRight = Long.MIN_VALUE / 2, lastLeft = Long.MIN_VALUE / 2;
        volatile boolean closing, open = true;   // Folia: read by global timers (panels, menus)
        /** Wheel notches waiting for the next tick, whether that tick's task is queued, the client's last hotbar slot. */
        int pendingScroll, lastWheelSlot = -1;
        boolean scrollQueued;
        /** Folia: a canvas tick of this screen is queued on its player's thread; its own tick count (pointer samples). */
        volatile boolean tickQueued;
        long ownTicks;
        /** True once the screen is drawn ({@link #buildVisuals}); the click box exists before that. */
        boolean built;
        /** Rotation last handed to the hover by {@link ScreenRuntime#followRotations()} (0.77.0). */
        float followYaw = Float.NaN, followPitch = Float.NaN;
        /** Folia: a rotation check of this screen is queued on its player's thread. */
        volatile boolean followQueued;

        /** True while this screen holds the player's hidden hand (the state before is kept per player in {@link HandHiding}). */
        boolean handHidden;
        /** True while the client was told its off hand is empty; the real item never left the off hand. */
        boolean offHandHidden;

        /**
         * The client draws the empty arm (and a held item) over the bottom-right of every PINNED screen and clears depth
         * before it, so nothing can cover it. An invisible player draws no empty arm, and an empty hotbar slot no item;
         * clicks and head rotation stay as they are. Restored on close.
         * <p>
         * The off hand (0.66.2) is drawn over the bottom-left the same way. There is no empty slot to switch to, so only
         * this player's client is told the off hand is empty (an equipment packet, like the hidden blocks); the server
         * keeps the item where it is, so nothing can be lost or duplicated. {@link #showHand} sends the real item again.
         * <p>
         * 0.71.1: the invisible flag, the weather (rain falls closer than the backdrop) and the held slot go through
         * {@link HandHiding}, once per player: a player who is invisible already is not touched, and the state before
         * is taken only by the first screen.
         */
        void hideHand() {
            if (mode != ScreenSpec.Mode.PINNED || handHidden) return;
            handHidden = true;
            hideOffHand();
            hiding.hide(player, this);
        }

        void showHand() {
            hud.show(player, this);   // 0.74.0: only when this screen is the one holding the HUD
            showOffHand();   // first: also when hiding the main hand failed after the off hand was hidden
            if (!handHidden) return;
            handHidden = false;
            hiding.show(player, this);
        }

        /** Tells only this player's client that its off hand is empty; the server-side item stays. */
        private void hideOffHand() {
            try {
                var inventory = player.getInventory();
                if (inventory == null) return;
                org.bukkit.inventory.ItemStack off = inventory.getItemInOffHand();
                if (emptyStack(off)) return;
                player.sendEquipmentChange(player, org.bukkit.inventory.EquipmentSlot.OFF_HAND, new org.bukkit.inventory.ItemStack(Material.AIR));
                offHandHidden = true;
            } catch (RuntimeException | LinkageError failure) {
                offHandHidden = false;
            }
        }

        /** Sends the off-hand item the server has now (it may have changed meanwhile); nothing to do for a player who left. */
        private void showOffHand() {
            if (!offHandHidden) return;
            offHandHidden = false;
            try {
                if (!player.isOnline() || player.getInventory() == null) return;
                org.bukkit.inventory.ItemStack off = player.getInventory().getItemInOffHand();
                player.sendEquipmentChange(player, org.bukkit.inventory.EquipmentSlot.OFF_HAND,
                        off == null ? new org.bukkit.inventory.ItemStack(Material.AIR) : off);
            } catch (RuntimeException | LinkageError ignored) { }
        }

        /** No item: null or air (an item stack is never cave or void air). */
        private static boolean emptyStack(org.bukkit.inventory.ItemStack item) {
            return item == null || item.getType() == Material.AIR;
        }

        /** How to reopen this screen for Back, or null. */
        final Origin origin;

        Session(Plugin owner, Player player, ScreenSpec spec, ScreenSpec.Mode mode) { this(owner, player, spec, mode, null); }

        Session(Plugin owner, Player player, ScreenSpec spec, ScreenSpec.Mode mode, Origin origin) {
            this.origin = origin;
            this.owner = owner;
            this.player = player;
            this.spec = spec;
            this.mode = mode;
            this.saved = player.getLocation().clone();
            this.eye = player.getEyeLocation().clone();
            this.anchorYaw = eye.getYaw();
            this.anchorPitch = Math.max(-60f, Math.min(60f, eye.getPitch()));
            this.layout = withBack(player, origin, spec.layout());
            this.fit = viewFit(layout);
            this.holesAsked = holesWanted(player);
            this.look = backgroundFor(player, spec.backdrop());
            if (mode == ScreenSpec.Mode.PINNED && look.opacity() > 0 && !look.opaque()) near = ScreenBackground.SEE_THROUGH_NEAR;
            indexWidgets(layout);
        }

        private void indexWidgets(ScreenLayout current) {
            for (ScreenWidget widget : current.widgets()) {
                // ItemStack is mutable and providers may reuse it between renders.
                if (widget.icon() instanceof org.bukkit.inventory.ItemStack stack) {
                    widget = new ScreenWidget(widget.id(), widget.kind(), widget.u(), widget.v(), widget.width(), widget.height(),
                            widget.text(), widget.enabled(), stack.clone(), widget.textHeight(), widget.fill(), widget.align(),
                            widget.selected(), widget.highlight());
                }
                widgets.put(widget.id(), widget);
            }
            boolean inventory = spec.id().startsWith("inventory:");
            terminal = inventory && widgets.containsKey("terminal-base");
            hub = inventory && widgets.containsKey("hub-base");
            equipmentSidebar = inventory && widgets.containsKey("equipment-0-frame");
        }

        void build() {
            closeClientScreen();
            // The black room is centred on the block of the eye: seat the viewer so the eye is in that block's centre (also
            // in height), so every wall is as far away as the room allows and cannot cut the panel corners.
            Location seat = saved;
            if (mode == ScreenSpec.Mode.PINNED && look.room()) {
                seat = saved.clone();
                seat.setX(saved.getBlockX() + 0.5);
                seat.setZ(saved.getBlockZ() + 0.5);
                double eyeHeight = player.getEyeHeight();
                if (eyeHeight > 0) seat.setY(Math.floor(saved.getY() + eyeHeight) + 0.5 - eyeHeight);
            }
            mount = entities.mount(player, seat);
            if (mount != null) mount.addPassenger(player);
            // 0.74.0: at once, not with the visuals: a screen that replaces another one takes the hidden HUD over in the
            // same tick, so the HUD does not flash between two screens
            if (mode == ScreenSpec.Mode.PINNED) {
                boolean hidden = hud.hide(player, this);
                pixelStep = ScreenProfiles.terminalPixelStep(core, player, hidden) / fit;   // 0.88.4: on-screen pixels of the fitted panel
            }
            // 0.65.0: the click box is spawned at once, not with the visuals two ticks later. When this screen replaces
            // another one, the old box goes and the new one comes in the same tick, so the mouse button that is still
            // down from the click never finds the world behind the screens. The player is inside the box either way
            // (3 blocks high around the eye; sitting moves the eye by less than a block).
            interaction = entities.interaction(player, eye.clone().subtract(0, 1.5, 0), 3f, 3f);
            laterFor(player, () -> {
                if (!open) return;
                // 0.74.0: the game shows "Press Left Shift to dismount" for 3 s after every mount, over the screen's
                // footer; an empty action bar replaces that overlay at once. 0.83.1: also any action bar text a plugin
                // sent before the screen opened (further text is held back while the HUD is hidden, see ChatHold)
                if (mount != null || hud.holds(player)) Vystorm.vystorm_core.compat.PlatformCompat.sendActionBar(player, net.kyori.adventure.text.Component.empty());
                Location seated = player.getEyeLocation().clone();
                seated.setYaw(anchorYaw);
                seated.setPitch(eye.getPitch());
                eye = seated;
                buildVisuals();
            });
        }

        void buildVisuals() {
            hideHand();
            Carry before = carry;
            carry = null;
            if (before != null) adopt(before);
            if (blackRoom == null) hideNearBlocks();
            hideNearEntities();
            centreClickBox();
            updateHoles();
            // not in the dark room (owner 2026-12-15: "not needed in a black box and only disturbs", on wide screens a black
            // band behind the panel): the room alone gives the black
            if (mode == ScreenSpec.Mode.PINNED && look.opacity() > 0 && blackRoom == null) backdrop = entities.text(player, panelLocation(), this::placeBackdrop);
            background = entities.text(player, panelLocation(), d -> placeBackground(d));
            spawnBackgroundParts();
            spawnWidgets();
            if (mode == ScreenSpec.Mode.PINNED) {
                follow = ask(pointerFollows, player);
                mirrored = !follow && ask(pointerMirrors, player);
                pointer = spawnPointer();
                packPointer = spawnPackPointer();
            }
            // 0.66.2: no draw() pass here: every widget is complete in its spawn, a second pass only wrote the same values
            built = true;
            // 0.88.1: the screen this one replaced goes only after the new one is drawn (no frame without a screen), and a
            // moment later still: the client renders a new display entity only from its first client tick on, so removing the old
            // drawing in the same tick left one empty frame on 26.3. 0.88.2: but kept fully visible for that tick, both menus
            // showed on top of each other for a frame; now it is made invisible in this tick (zero scale, which the client
            // applies on the same client tick that first draws the new displays) and removed a tick later
            if (before != null) {
                before.hideDrawing(player);
                List<Location> keep = hidden;
                try { laterFor(player, 1L, () -> before.release(player, keep)); }
                catch (RuntimeException | LinkageError notScheduled) { before.release(player, keep); }
            }
        }

        /**
         * 0.88.1: takes over what the replaced screen left: its hidden entities, and its black room when this screen
         * would build the same room around the same seat. Everything else of it goes after this screen is drawn.
         */
        private void adopt(Carry before) {
            nearby.adopt(before.nearby);
            if (before.room != null && mode == ScreenSpec.Mode.PINNED && look.room() && sameBlock(before.roomEye, eye)) {
                blackRoom = before.room;
                before.room = null;
                near = blackRoom.fit(eye, BlackRoom.PANEL_REACH * viewCorner());
            }
        }

        /**
         * 0.88.1: this screen is replaced by another one (see {@link ScreenRuntime#openReplacing}): instead of taking
         * its room, hidden blocks and drawn entities away (the world flashed for a few frames until the next screen
         * was drawn, "the black flickers when switching menus"), they are handed to the next screen, which removes
         * them once it is drawn. Mount and click box go at once: the next screen has its own from the first tick.
         */
        private void leaveForNext(Carry next) {
            next.room = blackRoom;
            next.roomEye = eye == null ? null : eye.clone();
            blackRoom = null;
            next.hidden.addAll(hidden);
            hidden.clear();
            next.nearby = nearby;
            for (Entity e : allEntities()) if (e != null && e != mount && e != interaction) next.entities.add(e);
            displays.clear();
            Carry earlier = carries.put(player.getUniqueId(), next);
            if (earlier != null) earlier.release(player, List.of());
        }

        /** Puts the click box around the seated eye, where it was spawned before 0.65.0. */
        private void centreClickBox() {
            if (interaction == null) { interaction = entities.interaction(player, eye.clone().subtract(0, 1.5, 0), 3f, 3f); return; }
            try {
                Location at = eye.clone().subtract(0, 1.5, 0);
                Location now = interaction.getLocation();
                if (now != null && now.distanceSquared(at) > 0.01) {
                    at.setYaw(now.getYaw());
                    at.setPitch(now.getPitch());
                    Vystorm.vystorm_core.compat.PlatformCompat.teleport(interaction, at, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
                }
            } catch (RuntimeException | LinkageError keepsItsPlace) { }
        }

        // -- placement --

        private Location panelLocation() {
            if (mode == ScreenSpec.Mode.PINNED) return eye.clone();
            ScreenGeometry.Vec n = ScreenGeometry.direction(anchorYaw, anchorPitch);
            Location at = eye.clone().add(n.x() * FLOATING_DISTANCE, n.y() * FLOATING_DISTANCE, n.z() * FLOATING_DISTANCE);
            at.setYaw(anchorYaw + 180f);
            at.setPitch(-anchorPitch);
            return at;
        }

        private Location pointerLocation() {
            ScreenGeometry.Vec n = ScreenGeometry.direction(anchorYaw, anchorPitch);
            // nearer than every panel layer (26.3 draws text displays far to near), also when the screen is drawn nearer (near)
            double r = PINNED_DISTANCE * near;
            Location at = eye.clone().add(n.x() * r, n.y() * r, n.z() * r);
            at.setYaw(anchorYaw + 180f);
            at.setPitch(-anchorPitch);
            return at;
        }

        /**
         * Panel units → offset in the display's local frame; FLOATING scales by distance so both modes look equal.
         * PINNED: moved along the view ray to the sort distance of its stacking {@code layer} (see
         * {@link ScreenGeometry#layerScale}); {@code widthPx} and {@code lines} estimate the text block for that.
         */
        private Transformation transform(double x, double bottomY, double scale, double widthPx, int lines, int layer) {
            boolean pinned = mode == ScreenSpec.Mode.PINNED;
            double k = pinned ? 1.0 : FLOATING_DISTANCE;
            if (pinned) {
                x *= fit; bottomY *= fit; scale *= fit;   // 0.88.4: drawn smaller when the panel is larger than the view
                double[] o = ScreenGeometry.textOrigin(x, bottomY, scale, scale, widthPx, lines);
                double f = ScreenGeometry.layerScale(o[0], o[1], PINNED_DISTANCE, layer, PINNED_DISTANCE * near, layerStep);
                float s = (float) (scale * f);
                return new Transformation(new Vector3f((float) (x * f), (float) (bottomY * f), (float) (-PINNED_DISTANCE * f)),
                        new Quaternionf(), new Vector3f(s, s, s), new Quaternionf());
            }
            Vector3f translation = new Vector3f((float) (x * k), (float) (bottomY * k), (float) ScreenGeometry.floatingDepth(layer));
            float s = (float) (scale * k);
            return new Transformation(translation, new Quaternionf(), new Vector3f(s, s, s), new Quaternionf());
        }

        /** Stacking layers {box, content} per widget id (PINNED draw order on 26.3 clients), set in {@link #spawnWidgets}. */
        final Map<String, int[]> layerOf = new HashMap<>();
        /** Step between the PINNED sort distances of two layers, for the highest layer in {@link #layerOf} (0.88.2). */
        double layerStep = ScreenGeometry.LAYER_STEP;

        private int boxLayer(ScreenWidget widget) { int[] l = layerOf.get(widget.id()); return l == null ? 1 : l[0]; }

        private int contentLayer(ScreenWidget widget) { int[] l = layerOf.get(widget.id()); return l == null ? 2 : l[1]; }

        private void computeLayers() {
            List<ScreenWidget> list = List.copyOf(widgets.values());
            List<double[]> rects = new java.util.ArrayList<>(list.size());
            List<Boolean> boxed = new java.util.ArrayList<>(list.size());
            List<Boolean> bare = new java.util.ArrayList<>(list.size());
            for (ScreenWidget w : list) {
                // A carried stack may overlap every slot as the pointer moves.
                rects.add(carriedIcon(w) ? new double[] {0, 0, layout.width(), layout.height()}
                        : new double[] {w.u(), w.v(), w.width(), w.height()});
                boxed.add(hasBox(w));
                // a FILL draws only its box, never a label or icon (spawnWidget)
                bare.add(w.kind() == ScreenWidget.Kind.FILL);
            }
            int[][] layers = ScreenGeometry.layers(rects, boxed, bare);
            layerOf.clear();
            int top = 0;
            for (int i = 0; i < list.size(); i++) {
                layerOf.put(list.get(i).id(), layers[i]);
                top = Math.max(top, layers[i][1]);
            }
            // 0.88.2: every layer its own sort distance on 26.3; above layer 6 they used to share one and sorted at random
            layerStep = ScreenGeometry.layerStep(top);
        }

        private void common(TextDisplay d) {
            d.setBillboard(mode == ScreenSpec.Mode.PINNED ? Display.Billboard.CENTER : Display.Billboard.FIXED);
            d.setSeeThrough(mode == ScreenSpec.Mode.PINNED);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setLineWidth(1000);
        }

        private void placeBackground(TextDisplay d) {
            common(d);
            if (holes) { placePiece(d, backgroundPieces().get(0)); return; }
            solidAt(d, 0, 0, layout.width() + PANEL_BORDER, layout.height() + PANEL_BORDER, mode == ScreenSpec.Mode.PINNED ? 0 : 0.008, 0x1B1F27, 235, 0);
        }

        // -- C0 experiment: panel holes over map widgets (26.3 draws maps before see-through text) --

        /**
         * True for a PINNED screen that cuts holes ({@link #holesWanted}) and has a map widget; set when the visuals are
         * built and again with every new layout (0.74.0: a layout may gain or lose its map).
         */
        boolean holes;

        private void updateHoles() {
            holes = mode == ScreenSpec.Mode.PINNED && holesAsked && maps.supported()
                    && widgets.values().stream().anyMatch(w -> w.kind() == ScreenWidget.Kind.MAP);
            if (holes) { try { mapsBeforeText = !mapsDrawable.test(player); } catch (RuntimeException failed) { mapsBeforeText = false; } }
        }

        /** Extra rectangles of fills that a map cut into pieces (0.74.0), per widget id; the widget's box carries the first. */
        final Map<String, List<TextDisplay>> boxParts = new LinkedHashMap<>();

        /** The map widgets in centre-origin panel units {x0, y0, x1, y1} (y up). */
        private List<double[]> mapRects() {
            List<double[]> maps = new java.util.ArrayList<>();
            for (ScreenWidget w : widgets.values()) {
                if (w.kind() != ScreenWidget.Kind.MAP) continue;
                double x0 = w.u() - layout.width() / 2, top = layout.height() / 2 - w.v();
                maps.add(new double[] { x0, top - w.height(), x0 + w.width(), top });
            }
            return maps;
        }

        /**
         * The rectangles a widget's box is drawn as, centre-origin {x0, y0, x1, y1}: the whole box, or with holes for a
         * FILL the parts beside the maps (empty = the maps cover it all). 26.3 draws see-through text after the maps, so a
         * fill over a map (a tutorial's picture frame, a plugin's detail pane) would cover it like the panel did.
         */
        List<double[]> boxPieces(ScreenWidget widget) {
            double[] whole = whole(widget);
            if (!holes || widget.kind() != ScreenWidget.Kind.FILL) return List.of(whole);
            return PanelHoles.pieces(whole, mapRects());
        }

        private double[] whole(ScreenWidget widget) {
            double x0 = widget.u() - layout.width() / 2, top = layout.height() / 2 - widget.v();
            return new double[] { x0, top - widget.height(), x0 + widget.width(), top };
        }
        /**
         * The client draws maps before see-through text (26.3: FeatureRenderDispatcher runs solid, translucent, then
         * see-through), so a see-through pointer lies on top of a map. 26.2 draws maps after text: there the pointer
         * must stay depth-tested as before, even in the experiment.
         */
        boolean mapsBeforeText;
        /** The player was in {@link #holesFor} when this screen opened (the visuals come a few ticks later). */
        final boolean holesAsked;
        /** Background rectangles after the first one (which the {@link #background} display carries). */
        final List<TextDisplay> backgroundParts = new java.util.ArrayList<>();

        /** The panel background minus the map widgets, in centre-origin panel units {x0, y0, x1, y1} (y up). */
        List<double[]> backgroundPieces() {
            double hw = (layout.width() + PANEL_BORDER) / 2, hh = (layout.height() + PANEL_BORDER) / 2;
            List<double[]> maps = new java.util.ArrayList<>();
            for (ScreenWidget w : widgets.values()) {
                if (w.kind() != ScreenWidget.Kind.MAP) continue;
                double x0 = w.u() - layout.width() / 2, top = layout.height() / 2 - w.v();
                maps.add(new double[] { x0, top - w.height(), x0 + w.width(), top });
            }
            List<double[]> pieces = PanelHoles.pieces(new double[] { -hw, -hh, hw, hh }, maps);
            return pieces.isEmpty() ? List.of(new double[] { 0, 0, 0, 0 }) : pieces;
        }

        private void placePiece(TextDisplay d, double[] r) {
            common(d);
            double w = r[2] - r[0], h = r[3] - r[1];
            solidAt(d, (r[0] + r[2]) / 2, (r[1] + r[3]) / 2, Math.max(w, 1e-4), Math.max(h, 1e-4), 0, 0x1B1F27, w > 0 && h > 0 ? 235 : 0, 0);
        }

        /** Spawns the background rectangles after the first (before the widgets, so 26.2 draws them first too). */
        private void spawnBackgroundParts() {
            if (!holes) return;
            List<double[]> pieces = backgroundPieces();
            for (int i = 1; i < pieces.size(); i++) {
                double[] r = pieces.get(i);
                backgroundParts.add(entities.text(player, panelLocation(), d -> placePiece(d, r)));
            }
        }

        /** PINNED only: a dim, screen-filling backdrop behind the panel, like the dark background of vanilla menus. */
        private void placeBackdrop(TextDisplay d) {
            common(d);
            // Depth-tested (not see-through): the world behind it (clouds, sign texts, block outlines) is drawn after see-through
            // text and would otherwise show through (26.2 drew clouds over the see-through panel). Nearer blocks are hidden by
            // hideNearBlocks when it is opaque; the half-transparent one lies so close (SEE_THROUGH_NEAR) that no block gets nearer.
            d.setSeeThrough(false);
            solid(d, BACKDROP_WIDTH, BACKDROP_HEIGHT, BACKDROP_DEPTH, look.rgb(), look.opacity());
        }

        /**
         * One stretched {@link ScreenShader#SOLID} glyph covering {@code width x height} panel units centred on the panel
         * centre, {@code depth} panel units behind it. The 8 px glyph sits 1 px above the text block's bottom edge.
         */
        private void solid(TextDisplay d, double width, double height, double depth, int rgb, int opacity) {
            solidAt(d, 0, 0, width, height, depth, rgb, opacity, -1);
        }

        /**
         * Like {@link #solid} but centred on {@code (cx, cy)} (panel units from the panel centre, x right, y up). PINNED
         * with {@code layer >= 0}: moved along the view ray to that stacking layer's sort distance; -1 keeps the place.
         */
        private void solidAt(TextDisplay d, double cx, double cy, double width, double height, double depth, int rgb, int opacity, int layer) {
            PlatformCompat.text(d, opacity <= 0 ? Component.empty() : Component.text(ScreenShader.SOLID).font(Key.key(ScreenShader.FONT)).color(TextColor.color(rgb & 0xFFFFFF)));
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setTextOpacity((byte) Math.max(26, Math.min(255, opacity)));
            boolean pinned = mode == ScreenSpec.Mode.PINNED;
            // 0.88.4: panel parts (layer >= 0) follow the view fit; the backdrop (layer -1) keeps its size
            double k = pinned ? (layer >= 0 ? fit : 1.0) : FLOATING_DISTANCE;
            float sx = (float) (width / GLYPH * k), sy = (float) (height / GLYPH * k);
            float y = (float) ((cy - height / 2) * k - sy * PIXEL);
            // A bitmap glyph advances one pixel more than it draws (9 vs 8 px), so the centred line puts the 8 px glyph half a
            // pixel right of centre: at this stretch that is width / 16. Measured in a real 26.2 client (2026-11-15).
            float x = (float) ((cx - width / 16) * k);
            if (pinned && layer >= 0) {
                // the glyph line is 9 px wide (8 px drawn + 1 advance): its sort origin is the box's top-left corner
                double[] o = ScreenGeometry.textOrigin(x, y, sx, sy, 9, 1);
                double z = PINNED_DISTANCE + depth;
                float f = (float) ScreenGeometry.layerScale(o[0], o[1], z, layer, PINNED_DISTANCE * near, layerStep);
                d.setTransformation(new Transformation(new Vector3f(x * f, y * f, (float) (-z * f)), new Quaternionf(), new Vector3f(sx * f, sy * f, f), new Quaternionf()));
                return;
            }
            // FLOATING: a stacking layer gets its own depth (0.84.0), so overlapping boxes no longer z-fight
            // PINNED (the backdrop): nearer and smaller by the factor near, so it looks the same
            float n = pinned ? (float) near : 1f;
            Vector3f translation = pinned ? new Vector3f(x * n, y * n, (float) -(PINNED_DISTANCE + depth) * n)
                    : new Vector3f(x, y, (float) (layer >= 0 ? ScreenGeometry.floatingDepth(layer) : -depth * k));
            d.setTransformation(new Transformation(translation, new Quaternionf(), new Vector3f(sx * n, sy * n, n), new Quaternionf()));
        }


        /**
         * Vertical centring for a small text in a box (buttons, tabs): when a fixed text height is at least half the box,
         * the line is lifted to the middle; tall boxes (menu tiles with the label under the icon) keep it at the bottom.
         */
        private double textLift(ScreenWidget widget) {
            double th = widget.textHeight();
            if (th <= 0 || widget.height() > 2 * th) return 0;
            return Math.max(0, (widget.height() - th) / 2);
        }
        /**
         * Spawn setup of a label or button text (0.66.2): everything known at spawn time, the text included, so the spawn
         * bundle the viewer gets first is complete. Before, the text came one tracker tick later, and a relayout showed
         * the boxes without their texts for a moment.
         */
        private void placeContent(TextDisplay d, ScreenWidget widget) {
            common(d);
            content(d, widget);
        }

        private void placePointer(TextDisplay d) {
            d.setBillboard(Display.Billboard.FIXED);
            // Maps are drawn after all text (26.2 phase order: texts, then translucent custom geometry). A see-through
            // pointer writes no depth and would vanish under a map; a depth-tested one that the shader pulls close to
            // the camera stays on top. Without maps the pointer keeps the proven see-through setup.
            // C0: where maps are drawn before text (26.3), a see-through pointer is drawn after them, so it stays on top
            d.setSeeThrough(mapFrames.isEmpty() || mapsBeforeText);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            Component glyph = Component.text(ScreenShader.POINTER).font(Key.key(ScreenShader.FONT)).color(TextColor.color(ScreenShader.MARKER_RGB));
            PlatformCompat.text(d, glyph);
            // 0.88.4: nearly transparent: Core's shader draws it opaque, a shader pack that replaces it does not draw it
            // (there it stood world-fixed, mirrored to the click point); the pack pointer stands in for it
            if (packPointerWanted()) d.setTextOpacity(ScreenShader.POINTER_OPACITY);
            float s = (float) (0.12 * near);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(s, s, s), new Quaternionf()));
        }

        /** 0.88.4: the server-moved pointer for shader packs is used (not with {@link #follow}, not mirrored). */
        private boolean packPointerWanted() {
            return mode == ScreenSpec.Mode.PINNED && !follow && !mirrored && ask(pointerPackPointer, player);
        }

        /** 0.88.4: after a pointer choice changed: the pack pointer comes or goes, the shader pointer's opacity with it. */
        private void syncPackPointer() {
            boolean wanted = packPointerWanted();
            if (wanted == (packPointer != null)) return;
            try {
                if (wanted) packPointer = spawnPackPointer();
                else { entities.remove(packPointer); packPointer = null; }
                if (pointer != null) pointer.setTextOpacity(wanted ? ScreenShader.POINTER_OPACITY : (byte) -1);
            } catch (RuntimeException | LinkageError gone) { }
        }

        /** 0.88.4: spawns {@link #packPointer} when wanted (after the shader pointer, so it is the topmost display too). */
        private TextDisplay spawnPackPointer() {
            if (!packPointerWanted()) return null;
            return entities.text(player, panelLocation(), d -> {
                placeFollowPointer(d);
                PlatformCompat.text(d, Component.text(ScreenShader.POINTER).font(Key.key(ScreenShader.FONT)).color(TextColor.color(ScreenShader.PACK_POINTER_RGB)));
            });
        }

        /** The shader pointer (world-fixed glyph) or, for {@link #follow}, the screen-fixed one the server moves. */
        private TextDisplay spawnPointer() {
            if (follow) return entities.text(player, panelLocation(), this::placeFollowPointer);
            return entities.text(player, pointerLocation(), this::placePointer);
        }

        /**
         * 0.76.0: a pointer without Core's shader: a CENTER billboard at the eye like the panel, in plain white (the
         * shader leaves it alone), turned by half a turn so it looks like the shader's mirrored glyph, at the click point.
         */
        private void placeFollowPointer(TextDisplay d) {
            d.setBillboard(Display.Billboard.CENTER);
            d.setSeeThrough(true);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            Component glyph = Component.text(ScreenShader.POINTER).font(Key.key(ScreenShader.FONT)).color(TextColor.color(0xFFFFFF));
            PlatformCompat.text(d, glyph);
            Optional<double[]> p = point(player.getLocation().getYaw(), player.getLocation().getPitch());
            d.setTransformation(followTransform(p.map(q -> q[0]).orElse(lastU), p.map(q -> q[1]).orElse(lastV)));
        }

        private Transformation followTransform(double u, double v) {
            // 0.88.4: a little nearer than every panel layer (26.3 draws see-through text back to front), same place on screen
            double k = near * 0.9;
            float s = (float) (0.12 * k);
            return new Transformation(
                    new Vector3f((float) ((u * fit + ScreenGeometry.TIP_RIGHT) * k), (float) ((v * fit + ScreenGeometry.TIP_UP) * k), (float) (-PINNED_DISTANCE * k)),
                    new Quaternionf().rotateZ((float) Math.PI), new Vector3f(s, s, s), new Quaternionf());
        }

        /**
         * Moves the following pointer to the last point at once. No interpolation: the client starts one only when the
         * interpolation start field changes, and setting the same delay again sends nothing (measured on 26.3: with
         * duration 1 the pointer stayed where it was spawned).
         */
        private void moveFollowPointer() {
            TextDisplay moved = follow ? pointer : packPointer;
            if (moved == null) return;
            try {
                moved.setTransformation(followTransform(lastU, lastV));
            } catch (RuntimeException | LinkageError gone) { }
        }

        /**
         * Compare both projections of this click before switching the open screen. Normal pointer: is the mirrored
         * reading the better one? Mirrored (0.88.2): is the normal shader reading the better one again (pack gone)?
         */
        private void watchMirrored(ScreenWidget hit, float yaw, float pitch, Optional<double[]> real) {
            // 0.88.4: with the pack pointer the visible pointer is where clicks land in both pipelines: nothing to detect
            if (!open || mode != ScreenSpec.Mode.PINNED || follow || pointer == null || packPointer != null || real.isEmpty() || !ask(pointerDetects, player)) return;
            var other = unfit(mirrored ? ScreenGeometry.pinnedPoint(anchorYaw, anchorPitch, yaw, pitch, PINNED_DISTANCE)
                    : ScreenGeometry.unshadedPoint(anchorYaw, anchorPitch, yaw, pitch, PINNED_DISTANCE));
            if (other.isEmpty() || !flip.click(layout, widgets.values(), real.get()[0], real.get()[1],
                    other.get()[0], other.get()[1], hit != null && hit.clickable() ? hit.id() : null)) return;
            // 0.79.0 (owner): keep the shader glyph and read it mirrored; the server-moved pointer stood still for him
            boolean restored = mirrored;
            mirrored = !mirrored;
            hover(point(yaw, pitch));
            try { (restored ? pointerRestored : pointerDetected).accept(player); } catch (RuntimeException | LinkageError failed) { }
        }

        /** 0.88.2: the player changed his pointer choice while this screen is open; applies it without a reopen. */
        void refreshPointer() {
            if (!open || !built || mode != ScreenSpec.Mode.PINNED || follow) return;
            boolean now = ask(pointerMirrors, player);
            flip.reset();
            if (now == mirrored) return;
            mirrored = now;
            syncPackPointer();
            Location at = player.getLocation();
            hover(point(at.getYaw(), at.getPitch()));
        }

        // -- drawing --

        /** In drawing order: a widget's box first, then its text or icon, so later widgets lie on top. */
        private void spawnWidgets() {
            computeLayers();
            for (ScreenWidget widget : widgets.values()) spawnWidget(widget);
        }

        private void spawnWidget(ScreenWidget widget) {
            if (hasBox(widget)) {
                boxes.put(widget.id(), entities.text(player, panelLocation(), d -> placeBox(d, widget)));
                if (holes && widget.kind() == ScreenWidget.Kind.FILL) spawnBoxParts(widget);
            }
            if (widget.kind() == ScreenWidget.Kind.ICON) icons.put(widget.id(), spawnIcon(widget));
            else if (widget.kind() == ScreenWidget.Kind.MAP && showMap(widget)) return;
            else if (widget.kind() != ScreenWidget.Kind.FILL) displays.put(widget.id(), entities.text(player, panelLocation(), d -> placeContent(d, widget)));
        }

        // -- maps (since 0.59.0) --

        /** Spawns the client-only frames of a PINNED map widget; false when the placeholder text must be shown instead. */
        private boolean showMap(ScreenWidget widget) {
            if (mode != ScreenSpec.Mode.PINNED || !maps.supported()) return false;
            boolean drawable;
            try { drawable = mapsDrawable.test(player); } catch (RuntimeException failed) { drawable = true; }
            if (!drawable && !holes) return false;
            ScreenMapCodec.Placement at = ScreenMapCodec.placement(eye.getX(), eye.getY(), eye.getZ());
            List<byte[]> tiles = mapTiles(widget);
            ScreenMapFrames.Handle handle = maps.show(player, at, tiles);
            if (handle == null) return false;
            mapFrames.put(widget.id(), handle);
            senders.put(widget.id(), new ScreenMapSender(tiles));
            return true;
        }

        // -- screen canvas: partial map sends, pointer samples, press --

        /** Sends pending map rectangles within this tick's budget for this viewer; asks for a tick while any are left. */
        void flushMaps() {
            if (senders.isEmpty()) return;
            boolean unlimited = nextTick == null;
            // start with another widget each time, so a busy animation cannot starve a second map widget
            List<Map.Entry<String, ScreenMapSender>> order = List.copyOf(senders.entrySet());
            int start = Math.floorMod(senderCursor++, order.size());
            for (int k = 0; k < order.size(); k++) {
                Map.Entry<String, ScreenMapSender> entry = order.get((start + k) % order.size());
                ScreenMapSender sender = entry.getValue();
                if (!sender.pending()) continue;
                ScreenMapFrames.Handle handle = mapFrames.get(entry.getKey());
                if (handle == null) continue;
                int left = unlimited ? Integer.MAX_VALUE : (int) Math.max(0, mapBudget - mapSpent);
                mapSpent += sender.flush(left, mapSpent == 0, handle::patch);
            }
            if (needsTick()) wantTick(this);
        }

        /** True while this screen has work for the next tick. */
        boolean needsTick() {
            if (pointerWidgets.stream().anyMatch(widgets::containsKey) || mapSpent > 0 || (press != null && press.down())) return true;
            for (ScreenMapSender sender : senders.values()) if (sender.pending()) return true;
            return false;
        }

        void onTick() {
            mapSpent = 0;
            flushMaps();
            if (built && pointerWidgets.stream().anyMatch(widgets::containsKey)) {
                Location at = player.getLocation();
                if (at != null) samplePointer(at.getYaw(), at.getPitch());
            }
            if (open && press != null && press.released(clock.getAsLong())) deliver(new ScreenInput.Press(true, false));
        }

        /** Delivers a {@link ScreenInput.Pointer} when the pointer is over a tracked widget, moved, and this tick had none. */
        void samplePointer(float yaw, float pitch) {
            if (!built || !open) return;
            Optional<double[]> p = point(yaw, pitch);
            String id = null;
            double u = 0, v = 0;
            if (p.isPresent()) {
                u = p.get()[0];
                v = p.get()[1];
                id = layout.hit(u, v).map(ScreenWidget::id).filter(pointerWidgets::contains).orElse(null);
            }
            if (pointerGate.offer(playerTasks != null ? ownTicks : ticks, id, u, v)) deliver(new ScreenInput.Pointer(id, u, v));
        }

        /** The widget's tiles with their shader headers, from its last pixels (dark until the plugin sets some). */
        List<byte[]> mapTiles(ScreenWidget widget) {
            ScreenWidget.MapGrid grid = widget.mapGrid();
            byte[] canvas = mapPixels.get(widget.id());
            if (canvas == null) {
                canvas = new byte[grid.pixelWidth() * grid.pixelHeight()];
                java.util.Arrays.fill(canvas, ScreenMapCodec.BIT_ZERO);
            }
            double left = widget.u() - layout.width() / 2, top = layout.height() / 2 - widget.v();
            double tw = widget.width() / grid.columns(), th = widget.height() / grid.rows();
            List<byte[]> tiles = new java.util.ArrayList<>(grid.columns() * grid.rows());
            for (int ty = 0; ty < grid.rows(); ty++) for (int tx = 0; tx < grid.columns(); tx++) {
                double g = mode == ScreenSpec.Mode.PINNED ? fit : 1.0;   // 0.88.4: the view fit
                byte[] header = ScreenMapCodec.header((left + (tx + 0.5) * tw) * g, (top - (ty + 0.5) * th) * g, tw / 2 * g, th / 2 * g);
                tiles.add(ScreenMapCodec.tile(canvas, grid.pixelWidth(), tx, ty, header));
            }
            return tiles;
        }

        private void removeMaps() {
            for (ScreenMapFrames.Handle handle : mapFrames.values()) handle.remove();
            mapFrames.clear();
            senders.clear();
        }

        private void placeBox(TextDisplay d, ScreenWidget widget) {
            common(d);
            drawBox(d, widget);
        }

        /** Gold when hovered or selected, else the widget's resting colour. */
        private void drawBox(TextDisplay d, ScreenWidget widget) {
            boolean lit = widget.selected() || (widget.clickable() && widget.id().equals(hovered));
            int argb = lit ? widget.litFill() : widget.restingFill();
            if (holes && widget.kind() == ScreenWidget.Kind.MAP) argb = 0;   // C0: nothing see-through over a map
            if (holes && widget.kind() == ScreenWidget.Kind.FILL) {
                // 0.74.0: a fill over a map is cut around it; the box carries the first piece, spawnBoxParts the others
                List<double[]> pieces = boxPieces(widget);
                if (pieces.isEmpty()) drawPiece(d, widget, whole(widget), 0);   // a fill the maps cover completely
                else drawPiece(d, widget, pieces.get(0), argb);
                return;
            }
            double cx = widget.u() + widget.width() / 2 - layout.width() / 2;
            double cy = layout.height() / 2 - (widget.v() + widget.height() / 2);
            solidAt(d, cx, cy, widget.width(), widget.height(), mode == ScreenSpec.Mode.PINNED ? 0 : 0.004, argb, argb >>> 24, boxLayer(widget));
        }

        private void drawPiece(TextDisplay d, ScreenWidget widget, double[] r, int argb) {
            double w = r[2] - r[0], h = r[3] - r[1];
            solidAt(d, (r[0] + r[2]) / 2, (r[1] + r[3]) / 2, w, h, mode == ScreenSpec.Mode.PINNED ? 0 : 0.004,
                    argb, argb >>> 24, boxLayer(widget));
        }

        /** The pieces after the first of a FILL that a map cuts (0.74.0), spawned right after the widget's box. */
        private void spawnBoxParts(ScreenWidget widget) {
            List<double[]> pieces = boxPieces(widget);
            if (pieces.size() < 2) return;
            List<TextDisplay> parts = new java.util.ArrayList<>(pieces.size() - 1);
            for (int i = 1; i < pieces.size(); i++) {
                double[] r = pieces.get(i);
                parts.add(entities.text(player, panelLocation(), d -> { common(d); drawPiece(d, widget, r, widget.restingFill()); }));
            }
            boxParts.put(widget.id(), parts);
        }

        /** Item icon centred in the widget box, as large as the box's smaller side. */
        /**
         * Icons are texture sprites drawn as text (26.x {@code object} components), so they share the see-through text
         * layer and the backdrop cannot hide them. Servers whose API lacks object components get an item display.
         */
        private ScreenWidget atPointer(ScreenWidget icon) {
            return ScreenWidget.icon(icon.id(), layout.width() / 2 + lastU, layout.height() / 2 - lastV,
                    icon.width(), icon.height(), icon.icon());
        }

        private boolean carriedIcon(ScreenWidget widget) {
            return InventoryScreenLayout.CARRIED.equals(widget.id()) && spec.id().startsWith("inventory:");
        }

        private Display spawnIcon(ScreenWidget requested) {
            ScreenWidget widget = carriedIcon(requested) ? atPointer(requested) : requested;
            if (ownModel(widget.icon())) return entities.item(player, panelLocation(), d -> placeIcon(d, widget));   // a sprite glyph only knows vanilla items
            try {
                Component glyph = iconGlyph(widget);
                return entities.text(player, panelLocation(), d -> placeSpriteIcon(d, widget, glyph));
            } catch (LinkageError olderApi) {
                return entities.item(player, panelLocation(), d -> placeIcon(d, widget));
            }
        }

        /** An item with an own {@code item_model}: drawn as the real item (item display), not as a vanilla sprite. */
        private static boolean ownModel(Object icon) {
            return icon instanceof org.bukkit.inventory.ItemStack stack && stack.hasItemMeta()
                    && Vystorm.vystorm_core.compat.ItemCompat.model(stack.getItemMeta()) != null;
        }

        private Component iconGlyph(ScreenWidget widget) {
            Object icon = widget.icon();
            String material = icon instanceof org.bukkit.inventory.ItemStack stack ? stack.getType().name() : String.valueOf(icon);
            ScreenHeads.Head head = ScreenHeads.of(icon);
            return head != null ? SpriteGlyphs.head(head) : spriteGlyph(ScreenSprites.of(material));
        }

        private static Component spriteGlyph(ScreenSprites.Sprite sprite) {
            return SpriteGlyphs.glyph(sprite.atlas(), sprite.sprite());
        }

        /** An 8 px sprite glyph scaled to the widget box's smaller side, centred in the box. */
        private void placeSpriteIcon(TextDisplay d, ScreenWidget widget, Component glyph) {
            common(d);
            PlatformCompat.text(d, glyph);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            positionSprite(d, widget);
        }

        private void positionSprite(TextDisplay d, ScreenWidget widget) {
            boolean pinned = mode == ScreenSpec.Mode.PINNED;
            double k = pinned ? 1.0 : FLOATING_DISTANCE, size = Math.min(widget.width(), widget.height());
            float s = (float) (size / GLYPH * k);
            double x = widget.u() + widget.width() / 2 - layout.width() / 2;
            double bottom = layout.height() / 2 - (widget.v() + widget.height() / 2) - size / 2;
            float y = (float) (bottom * k - s * PIXEL);
            if (pinned) {
                // 0.88.4: the view fit (size and place around the centre; k is 1 for PINNED)
                s = (float) (s * fit); x *= fit; y = (float) (bottom * fit - s * PIXEL);
                // a sprite glyph line is about 9 px wide (8 px + 1 advance)
                double[] o = ScreenGeometry.textOrigin(x, y, s, s, 9, 1);
                float f = (float) ScreenGeometry.layerScale(o[0], o[1], PINNED_DISTANCE, contentLayer(widget), PINNED_DISTANCE * near, layerStep);
                d.setTransformation(new Transformation(new Vector3f((float) x * f, y * f, (float) -PINNED_DISTANCE * f), new Quaternionf(), new Vector3f(s * f, s * f, s * f), new Quaternionf()));
                return;
            }
            Vector3f translation = new Vector3f((float) (x * k), y, (float) ScreenGeometry.floatingDepth(contentLayer(widget)));
            d.setTransformation(new Transformation(translation, new Quaternionf(), new Vector3f(s, s, s), new Quaternionf()));
        }

        private void placeIcon(org.bukkit.entity.ItemDisplay d, ScreenWidget widget) {
            d.setBillboard(mode == ScreenSpec.Mode.PINNED ? Display.Billboard.CENTER : Display.Billboard.FIXED);
            Object icon = widget.icon();
            d.setItemStack(icon instanceof org.bukkit.inventory.ItemStack stack ? stack
                    : new org.bukkit.inventory.ItemStack(icon instanceof ScreenHeads.Head ? Material.PLAYER_HEAD : (Material) icon));
            positionItem(d, widget);
        }

        private void positionItem(org.bukkit.entity.ItemDisplay d, ScreenWidget widget) {
            double x = widget.u() + widget.width() / 2 - layout.width() / 2;
            double y = layout.height() / 2 - (widget.v() + widget.height() / 2);
            boolean pinned = mode == ScreenSpec.Mode.PINNED;
            double k = pinned ? 1.0 : FLOATING_DISTANCE;
            if (pinned) k = near;   // dark room and see-through: nearer and smaller, so it looks the same
            double g = pinned ? fit : 1.0;   // 0.88.4: the view fit (not the depth)
            float s = (float) (Math.min(widget.width(), widget.height()) * k * g);
            Vector3f translation = pinned ? new Vector3f((float) (x * k * g), (float) (y * k * g), (float) -(PINNED_DISTANCE - 0.01) * (float) k) : new Vector3f((float) (x * k), (float) (y * k), (float) Math.max(0.01, ScreenGeometry.floatingDepth(contentLayer(widget))));
            d.setTransformation(new Transformation(translation, new Quaternionf(), new Vector3f(s, s, s), new Quaternionf()));
        }

        private void draw(ScreenWidget widget) {
            TextDisplay box = boxes.get(widget.id());
            if (box != null && box.isValid()) drawBox(box, widget);
            if (widget.kind() == ScreenWidget.Kind.ICON || widget.kind() == ScreenWidget.Kind.FILL) return;
            TextDisplay d = displays.get(widget.id());
            if (d == null || !d.isValid()) return;
            content(d, widget);
        }

        /** Text, colour for the hover/disabled state, and the size and place that fit the text into the widget box. */
        private void content(TextDisplay d, ScreenWidget widget) {
            Component text = widget.text() instanceof Component c ? c : Component.text(String.valueOf(widget.text()));
            boolean lit = widget.selected() || (widget.id().equals(hovered) && widget.clickable());
            var hover = widgets.get(hovered);
            if ((terminal || hub || equipmentSidebar) && hover != null && hover.litIsBright()
                    && (lit || TerminalLayout.OVERLAY_SUFFIXES.stream().anyMatch(s -> widget.id().equals(hovered + s))))
                text = TerminalLayout.hoverText(text);
            else if (lit && widget.litIsBright()) text = hub ? TerminalLayout.hoverText(text)
                    : text.color(TextColor.color(0x252A33));
            else if (!widget.enabled() && widget.kind() != ScreenWidget.Kind.LABEL) text = text.color(TextColor.color(0x8A919C));
            fit(d, widget, text);
        }

        private void fit(TextDisplay d, ScreenWidget widget, Component text) {
            double pad = padOf(widget);
            double available = availableWidth(widget, widgets.values(), pixelStep, hub, equipmentSidebar);
            String plain = InventoryScreenLayout.plain(text);
            double scale = rowScale(widget, widgets.values(), terminal, pixelStep, hub, equipmentSidebar);
            if (!shortValue(widget) && canWrap(widget) && blockAdvance(text) * PIXEL * scale > available) {
                String[] two = splitInTwo(plain);
                if (two != null) {
                    text = Component.text(two[0] + "\n" + two[1]).style(text.style());
                    plain = two[0] + "\n" + two[1];
                }
            }
            double width = blockAdvance(text) * PIXEL;
            if (!shortValue(widget) && width * scale > available) {
                int room = (int) Math.floor(available / (scale * PIXEL));
                if (plain.indexOf('\n') >= 0) {
                    Component joined = Component.empty();
                    String[] lines = plain.split("\n", -1);
                    for (int i = 0; i < lines.length; i++) {
                        Component line = Component.text(lines[i]).style(text.style());
                        if (textWidth(lines[i]) > room) line = ellipsize(line, room, terminal);
                        joined = joined.append(i == 0 ? line : Component.newline().append(line));
                    }
                    text = joined;
                } else text = ellipsize(text, room, terminal);
                plain = InventoryScreenLayout.plain(text);
                width = blockAdvance(text) * PIXEL;
            }
            // TextDisplay centres its entire block even with LEFT/RIGHT line alignment. A blank ruler line gives
            // that block a known advance independent of the client's glyph widths. The visible line stays at the bottom.
            int ruler = 0;
            if (terminal && (widget.id().equals("hint") || widget.id().equals("capacity-value"))) {
                ruler = Math.max(1, plain.length() * 3);
                d.setAlignment(widget.align() == ScreenWidget.Align.START ? TextDisplay.TextAlignment.LEFT : TextDisplay.TextAlignment.RIGHT);
                d.setLineWidth(Math.max(1000, ruler * 4 + 8));
            }
            PlatformCompat.text(d, ruler == 0 ? text : Component.text(" ".repeat(ruler) + "\n").append(text));
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            int rulerWidth = ruler * 4;
            double x = widget.u() + widget.width() / 2 - layout.width() / 2;
            double shown = (rulerWidth > 0 ? rulerWidth * PIXEL : width) * scale;
            if (widget.align() == ScreenWidget.Align.START) x = widget.u() + pad + shown / 2 - layout.width() / 2;
            else if (widget.align() == ScreenWidget.Align.END) x = widget.u() + widget.width() - pad - shown / 2 - layout.width() / 2;
            double bottom = layout.height() / 2 - (widget.v() + widget.height()) + textLift(widget);
            String[] lines = plain.split("\n", -1);
            int widest = 0;
            for (String line : lines) widest = Math.max(widest, textWidth(line) - 2); // textWidth adds 2 px background padding
            d.setTransformation(transform(x, bottom, scale, Math.max(widest, rulerWidth),
                    lines.length + (rulerWidth > 0 ? 1 : 0), contentLayer(widget)));
        }

        // -- input --

        /** 0.88.4: a point in view units (distance 1) to panel units: the panel is drawn {@link #fit} times its size. */
        private Optional<double[]> unfit(Optional<double[]> view) {
            if (fit == 1.0) return view;
            return view.map(p -> new double[] { p[0] / fit, p[1] / fit });
        }

        /** 0.88.4: {@link ScreenGeometry#viewFit} of a PINNED layout for this player's Display profile; 1 for FLOATING. */
        private double viewFit(ScreenLayout l) {
            if (mode != ScreenSpec.Mode.PINNED || l == null) return 1.0;
            ScreenProfile view;
            try { view = ScreenProfiles.load(player); } catch (RuntimeException | LinkageError noPrefs) { view = ScreenProfile.DEFAULT; }
            return ScreenGeometry.viewFit(l.width() + PANEL_BORDER, l.height() + PANEL_BORDER, view.viewWidth(), view.viewHeight(),
                    view.viewHeight() / ScreenProfile.DEFAULT.viewHeight());
        }

        Optional<double[]> point(float yaw, float pitch) {
            if (mode == ScreenSpec.Mode.PINNED) return unfit(mirrored
                    ? ScreenGeometry.unshadedPoint(anchorYaw, anchorPitch, yaw, pitch, PINNED_DISTANCE)
                    : ScreenGeometry.pinnedPoint(anchorYaw, anchorPitch, yaw, pitch, PINNED_DISTANCE));
            return ScreenGeometry.floatingPoint(anchorYaw, anchorPitch, yaw, pitch, FLOATING_DISTANCE)
                    .map(p -> new double[] { p[0] / FLOATING_DISTANCE, p[1] / FLOATING_DISTANCE });
        }

        void hover(float yaw, float pitch) {
            hover(point(yaw, pitch));
        }

        private void hover(Optional<double[]> p) {
            String now = null;
            if (p.isPresent()) {
                lastU = p.get()[0];
                lastV = p.get()[1];
                now = layout.hit(lastU, lastV).map(ScreenWidget::id).orElse(null);
                moveFollowPointer();
                ScreenWidget carried = widgets.get(InventoryScreenLayout.CARRIED);
                if (carried != null && carriedIcon(carried)) {
                    Display display = icons.get(carried.id());
                    ScreenWidget moved = atPointer(carried);
                    if (display instanceof TextDisplay text) positionSprite(text, moved);
                    else if (display instanceof org.bukkit.entity.ItemDisplay item) positionItem(item, moved);
                }
            }
            if (java.util.Objects.equals(now, hovered)) return;
            String before = hovered;
            hovered = now;
            redrawHover(before);
            redrawHover(now);
            deliver(new ScreenInput.Hover(now));
        }

        private void redrawHover(String id) {
            if (id == null || !widgets.containsKey(id)) return;
            draw(widgets.get(id));
            if (terminal || hub || equipmentSidebar && id.startsWith("equipment-")) {
                for (String suffix : TerminalLayout.OVERLAY_SUFFIXES) {
                    ScreenWidget label = widgets.get(id + suffix);
                    if (label != null) draw(label);
                }
            }
        }

        void click(boolean right) {
            long now = clock.getAsLong();
            if (right) lastRight = now;
            else {
                // One left click arrives twice (attack on the click box and the arm swing): count it once. The time is
                // kept per player, not per screen: the second half of a click must not land on the screen that the
                // first half just opened (0.61.0: Back, then at once a tile of the parent).
                Long last = lastLeftClick.get(player.getUniqueId());
                if (last != null && now - last < 150) return;
                lastLeftClick.put(player.getUniqueId(), now);
                lastLeft = now;
            }
            UUID clicker = player.getUniqueId();
            lastClick.put(clicker, now);
            boolean outermost = clicking.add(clicker);
            try {
                Location at = player.getLocation();
                float yaw = at.getYaw(), pitch = at.getPitch();
                var real = point(yaw, pitch);
                ScreenLayout clickedLayout = layout;
                hover(real);
                ScreenWidget hit = hovered == null ? null : widgets.get(hovered);
                if (layout == clickedLayout) watchMirrored(hit, yaw, pitch, real);
                // Core's Back button: go to the parent screen; a screen with its own "back" of that id still gets the click
                // when there is no parent
                // 0.66.1: Back reopens the parent through plugin code: a handler run, not player input
                if (hit != null && hit.clickable() && BACK_ID.equals(hit.id())) {
                    boolean[] wentBack = {false};
                    ScreenDispatch.run(() -> wentBack[0] = back(player));
                    if (wentBack[0]) return;
                    // 0.87.0: Back took the place of the screen's Close and there is no parent any more: it closes
                    if (headerClose(spec.layout()) >= 0 && layout.widgets().stream().noneMatch(w -> CLOSE_ID.equals(w.id()))) {
                        deliver(new ScreenInput.Click(CLOSE_ID, lastU, lastV, right));
                        return;
                    }
                }
                deliver(new ScreenInput.Click(hit == null || !hit.clickable() ? null : hit.id(), lastU, lastV, right));
            } finally {
                // 0.65.0: the two halves of a click are told apart by time, and the second half waits in the server's
                // queue while the first is handled. A handler that takes longer than the window (a config save with a
                // reload took 3 s) let the second half through as a new click: one click toggled a switch twice. So
                // the window starts again when the handler is done.
                long done = clock.getAsLong();
                if (outermost) clicking.remove(clicker);
                lastClick.computeIfPresent(clicker, (id, at) -> Math.max(at, done));
                if (done > now) {
                    if (right) lastRight = done;
                    else {
                        lastLeft = done;
                        lastLeftClick.computeIfPresent(player.getUniqueId(), (id, at) -> Math.max(at, done));
                    }
                }
            }
        }

        void deliver(ScreenInput input) {
            // 0.66.1: world events the handler fires (protection probes) are plugin-made; ScreenWorldGuard lets them through
            try { ScreenDispatch.run(() -> spec.onInput().accept(this, input)); }
            catch (RuntimeException failure) {
                core.getLogger().warning("[Screens] " + owner.getName() + " screen " + spec.id() + " failed on " + input.getClass().getSimpleName() + ": " + failure);
            }
        }

        void collect(Set<UUID> live) {
            for (Entity e : allEntities()) if (e != null) live.add(e.getUniqueId());
        }

        private List<Entity> allEntities() {
            List<Entity> all = new java.util.ArrayList<>(boxes.values());
            all.addAll(displays.values());
            all.addAll(icons.values());
            all.addAll(backgroundParts);
            for (List<TextDisplay> parts : boxParts.values()) all.addAll(parts);
            all.add(background);
            all.add(backdrop);
            all.add(pointer);
            all.add(packPointer);
            all.add(interaction);
            all.add(mount);
            return all;
        }

        /** Distance factor of the corners of this player's view (1 straight ahead). */
        private double viewCorner() {
            ScreenProfile view;
            try { view = ScreenProfiles.load(player); } catch (RuntimeException | LinkageError noPrefs) { view = ScreenProfile.DEFAULT; }
            return Math.sqrt(1 + Math.pow(view.viewWidth() / 2, 2) + Math.pow(view.viewHeight() / 2, 2));
        }

        /**
         * Blocks closer to the eye than the PINNED backdrop would poke through it (a wall next to the player). With an
         * opaque backdrop they are sent as air to this player only; the world itself never changes. The dark style builds
         * the black room instead (no backdrop plane in it), and falls back to this when the room cannot be sent.
         */
        private void hideNearBlocks() {
            if (mode != ScreenSpec.Mode.PINNED || !look.opaque() || eye.getWorld() == null) return;
            // The backdrop is a flat plane: towards the screen corners it lies farther away (1 / cos of the angle), up to
            // 3 blocks on ultrawide screens.
            double corner = viewCorner();
            if (look.room()) {
                // Black maps only where the client draws maps before text (26.3 and newer); 26.2 draws them after all text,
                // over the see-through panel, so there the walls stay bare black concrete
                boolean framed;
                try { framed = !mapsDrawable.test(player); } catch (RuntimeException unknown) { framed = false; }
                blackRoom = new BlackRoom(eye);
                if (blackRoom.show(player, framed ? maps : null)) {
                    // the whole panel (its icons are depth-tested items) in front of the walls, even at the corners of the
                    // view: it comes nearer (and smaller), it looks the same
                    near = blackRoom.fit(eye, BlackRoom.PANEL_REACH * corner);
                    return;
                }
                blackRoom = null;
            }
            // Hide everything nearer than the plane at the corners of the player's view, plus 0.7 for resource packs whose
            // leaves reach half a block outside the block (Better Leaves).
            double reach = Math.min(6, (PINNED_DISTANCE + BACKDROP_DEPTH) * corner + 0.7);
            int r = (int) Math.ceil(reach);
            org.bukkit.block.data.BlockData air = null;
            for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
                Location at = new Location(eye.getWorld(), eye.getBlockX() + dx, eye.getBlockY() + dy, eye.getBlockZ() + dz);
                if (nearest(at) > reach) continue;
                org.bukkit.block.Block block = at.getBlock();
                if (block == null) continue;
                Material type = block.getType();
                if (type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR) continue;
                if (air == null) air = Material.AIR.createBlockData();
                hidden.add(at);
                player.sendBlockChange(at, air);
            }
        }

        /**
         * 0.88.1: a screen opened from the pause menu (ESC, "Vystorm Menu", "Main menu") was drawn under the pause
         * screen: a dialog closes back to the screen it came from. When the server has no container open for the player
         * (only their own inventory), closing it sends the one packet that makes the game drop whatever screen it shows
         * (pause, chat, own inventory), and changes nothing on the server. A real container stays alone: closing it here
         * would end a chest that a mirror screen belongs to.
         */
        private void closeClientScreen() {
            try {
                var view = player.getOpenInventory();
                if (view == null) return;
                var top = Vystorm.vystorm_core.compat.InventoryCompat.top(view);
                // the player's own 2x2 crafting grid (also in creative); a crafting table has 10 slots and is a real container
                if (top instanceof org.bukkit.inventory.CraftingInventory grid && grid.getSize() <= 5) player.closeInventory();
            } catch (RuntimeException | LinkageError unavailable) { }
        }

        /** 0.88.1: PINNED only; the follow timer sweeps again while the screen is open (entities that come or spawn). */
        void hideNearEntities() {
            if (mode != ScreenSpec.Mode.PINNED || !open) return;
            try { nearby.sweep(player, eye); }
            catch (RuntimeException | LinkageError failure) { core.getLogger().warning("[Screens] Hiding entities near " + player.getName() + " failed: " + failure); }
        }

        /** Distance from the eye to the nearest point of the block at {@code at}. */
        private double nearest(Location at) {
            double x = Math.max(at.getBlockX(), Math.min(eye.getX(), at.getBlockX() + 1)) - eye.getX();
            double y = Math.max(at.getBlockY(), Math.min(eye.getY(), at.getBlockY() + 1)) - eye.getY();
            double z = Math.max(at.getBlockZ(), Math.min(eye.getZ(), at.getBlockZ() + 1)) - eye.getZ();
            return Math.sqrt(x * x + y * y + z * z);
        }

        private void restoreBlocks() {
            if (blackRoom != null) {
                blackRoom.close(player);
                blackRoom = null;
            }
            if (player.isOnline()) for (Location at : hidden) player.sendBlockChange(at, at.getBlock().getBlockData());
            hidden.clear();
        }

        void teardown(boolean returnPlayer) {
            boolean handing = handOver && built && mode == ScreenSpec.Mode.PINNED;
            Carry next = handing ? new Carry() : null;
            // the hidden HUD stays hidden for the next screen (it takes it over in build, or the leftovers give it back)
            if (next != null && hud.holds(player)) hud.handOver(player, next);
            showHand();
            closing = true;
            if (handing) {
                try { leaveForNext(next); }
                catch (RuntimeException | LinkageError failure) {
                    handing = false;
                    hud.show(player, next);
                    core.getLogger().warning("[Screens] Handing the screen of " + player.getName() + " over failed: " + failure);
                }
            }
            if (!handing) {
                try { nearby.showAll(player); }
                catch (RuntimeException | LinkageError failure) { core.getLogger().warning("[Screens] Showing entities to " + player.getName() + " failed: " + failure); }
                try { restoreBlocks(); }
                catch (RuntimeException | LinkageError failure) {
                    core.getLogger().warning("[Screens] Restoring backdrop for " + player.getName() + " failed: " + failure);
                }
            }
            // closed before it was drawn: what the screen before it left goes now
            Carry left = carry;
            carry = null;
            if (left != null) left.release(player, List.of());
            removeMaps();
            if (mount != null) mount.removePassenger(player);
            for (Entity e : allEntities()) {
                if (e == null) continue;
                if (handing && e != mount && e != interaction) continue;   // the next screen removes them once it is drawn
                try { entities.remove(e); } catch (RuntimeException | LinkageError gone) { }   // 0.71.1: one failed removal must not keep the others
            }
            displays.clear();
            if (returnPlayer && player.isOnline()) {
                Location back = saved.clone();
                back.setYaw(player.getLocation().getYaw());
                back.setPitch(player.getLocation().getPitch());
                Vystorm.vystorm_core.compat.PlatformCompat.teleport(player, back, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
            }
        }

        void finish(ScreenInput.Reason reason, boolean returnPlayer) {
            if (!open) return;
            open = false;
            try { teardown(returnPlayer); }
            catch (RuntimeException | LinkageError failure) {
                core.getLogger().warning("[Screens] Closing " + spec.id() + " for " + player.getName() + " failed: " + failure);
            } finally { showHand(); }   // 0.71.1: also when the teleport back or a block restore failed
            // screen canvas: a hold that is still down ends before Closed, so Closed stays the last input
            if (press != null && press.end()) deliver(new ScreenInput.Press(true, false));
            pointerWidgets.clear();
            deliver(new ScreenInput.Closed(reason));
        }

        // -- ScreenSession --

        @Override public Player player() { return player; }
        @Override public ScreenSpec spec() { return spec; }
        @Override public ScreenSpec.Mode mode() { return mode; }
        @Override public boolean isOpen() { return open; }
        @Override public void close() { ScreenRuntime.this.close(player, ScreenInput.Reason.PLUGIN); }

        @Override public void setText(String widgetId, Object text) {
            ScreenWidget widget = widgets.get(widgetId);
            if (widget == null || !open) return;
            ScreenWidget changed = widget.withText(text);
            if (widget.equals(changed)) return;
            widgets.put(widgetId, changed);
            TextDisplay display = displays.get(widgetId);
            if (display != null) content(display, changed);
        }

        @Override public void setLayout(ScreenLayout requested) {
            if (!open || requested == null) return;
            final ScreenLayout next = withBack(player, origin, requested);
            if (layout.width() == next.width() && layout.height() == next.height()) {
                reconcile(next);
                return;
            }
            // Frame resize: new before old. The old set leaves the live maps at once (hover, clicks and draw() only ever see
            // the new set), but its entities are removed only after the new set and the pointer were shown, so the
            // client never has a frame with an empty panel body. Draw order on 26.2 (arrival order): the new set arrives
            // after the old one, so while both exist it lies on top; once the old set is gone the remaining order is
            // backdrop, background, new widgets in layout order, pointer: exactly the order of a fresh build. On 26.3 the
            // layer distances (0.66.1) decide, recomputed for the new set in spawnWidgets.
            List<Entity> old = new java.util.ArrayList<>(displays.size() + icons.size() + boxes.size());
            old.addAll(displays.values());
            old.addAll(icons.values());
            old.addAll(boxes.values());
            for (List<TextDisplay> parts : boxParts.values()) old.addAll(parts);
            List<ScreenMapFrames.Handle> oldMaps = List.copyOf(mapFrames.values());
            displays.clear();
            icons.clear();
            boxes.clear();
            boxParts.clear();
            mapFrames.clear();
            senders.clear();
            widgets.clear();
            flip.reset();
            layout = next;
            fit = viewFit(next);
            mapPixels.keySet().removeIf(id -> next.widgets().stream().noneMatch(w -> w.id().equals(id) && w.kind() == ScreenWidget.Kind.MAP));
            indexWidgets(next);
            if (mode == ScreenSpec.Mode.PINNED) pixelStep = ScreenProfiles.terminalPixelStep(core, player, hud.holds(player)) / fit;   // 0.88.4: on-screen pixels of the fitted panel
            hovered = null;
            if (built) {
                boolean hadHoles = holes;
                updateHoles();   // 0.74.0: the new layout may gain or lose its map
                if (background != null && background.isValid()) placeBackground(background);
                if (holes || hadHoles) { old.addAll(backgroundParts); backgroundParts.clear(); spawnBackgroundParts(); }   // C0: the maps may have moved
                if (holes != hadHoles && backdrop != null && backdrop.isValid()) placeBackdrop(backdrop);
                spawnWidgets();
                // the pointer must stay the last (topmost) display: the new one is shown after the new widgets, the
                // old one goes with the old set (both draw the same glyph at the same place meanwhile)
                if (pointer != null) {
                    old.add(pointer);
                    pointer = spawnPointer();
                }
                if (packPointer != null) {
                    old.add(packPointer);
                    packPointer = spawnPackPointer();
                }
            }
            for (Entity e : old) entities.remove(e);
            for (ScreenMapFrames.Handle handle : oldMaps) handle.remove();
            if (!built) return; // visuals not built yet: buildVisuals will spawn them
            hover(player.getLocation().getYaw(), player.getLocation().getPitch());
        }

        private void reconcile(ScreenLayout next) {
            var previous = new LinkedHashMap<>(widgets);
            boolean oldTerminal = terminal, oldHub = hub, oldSidebar = equipmentSidebar;
            double oldStep = pixelStep;
            boolean hadHoles = holes;
            boolean pointerSeeThrough = mapFrames.isEmpty() || mapsBeforeText;
            var oldRects = holes ? mapRects() : List.<double[]>of();
            var oldLayers = new HashMap<>(layerOf);
            double oldLayerStep = layerStep;
            layout = next;
            double oldFit = fit;
            fit = viewFit(next);
            flip.reset();
            widgets.clear();
            indexWidgets(next);
            if (mode == ScreenSpec.Mode.PINNED) pixelStep = ScreenProfiles.terminalPixelStep(core, player, hud.holds(player)) / fit;   // 0.88.4: on-screen pixels of the fitted panel
            mapPixels.keySet().removeIf(id -> !widgets.containsKey(id)
                    || !java.util.Objects.equals(previous.get(id).mapGrid(), widgets.get(id).mapGrid()));
            if (!built) return;
            updateHoles();
            boolean cutChanged = holes != hadHoles || holes && !java.util.Arrays.deepEquals(oldRects.toArray(), mapRects().toArray());
            if (cutChanged) {
                placeBackground(background);
                syncParts(backgroundParts, holes ? backgroundPieces() : List.of(), this::placePiece);
                if (holes != hadHoles && backdrop != null) placeBackdrop(backdrop);
            }
            boolean fitChanged = fit != oldFit;
            if (fitChanged && background != null && background.isValid() && !cutChanged) placeBackground(background);
            boolean styleChanged = terminal != oldTerminal || hub != oldHub || equipmentSidebar != oldSidebar || pixelStep != oldStep || fitChanged;
            boolean geometryChanged = ScreenLayoutDiff.geometryChanged(previous.values(), widgets.values());
            if (geometryChanged) computeLayers();
            for (ScreenWidget old : previous.values()) {
                ScreenWidget current = widgets.get(old.id());
                if (current == null || current.kind() != old.kind()) removeWidget(old.id());
            }
            for (ScreenWidget w : widgets.values()) {
                ScreenWidget old = previous.get(w.id());
                boolean layersChanged = oldLayerStep != layerStep || !java.util.Arrays.equals(oldLayers.get(w.id()), layerOf.get(w.id()));
                boolean cut = cutChanged && (w.kind() == ScreenWidget.Kind.FILL || w.kind() == ScreenWidget.Kind.MAP);
                var change = ScreenLayoutDiff.change(old, w, layersChanged || cut || styleChanged);
                switch (change) {
                    case KEEP -> { }
                    case ADD -> spawnWidget(w);
                    case REDRAW, TEXT -> {
                        if (change == ScreenLayoutDiff.Change.REDRAW) updateVisuals(w, old);
                        TextDisplay display = displays.get(w.id());
                        if (display != null) content(display, w);
                    }
                }
            }
            boolean seeThrough = mapFrames.isEmpty() || mapsBeforeText;
            if (pointer != null && !follow && pointerSeeThrough != seeThrough) pointer.setSeeThrough(seeThrough);
            if (!geometryChanged) return;
            var location = player.getLocation();
            var point = point(location.getYaw(), location.getPitch());
            String hit = point.flatMap(p -> layout.hit(p[0], p[1])).map(ScreenWidget::id).orElse(null);
            if (!java.util.Objects.equals(hit, hovered)) hover(point);
        }

        private void updateVisuals(ScreenWidget w, ScreenWidget old) {
            String id = w.id();
            TextDisplay box = boxes.get(id);
            if (hasBox(w)) {
                if (box == null) boxes.put(id, entities.text(player, panelLocation(), d -> placeBox(d, w)));
                else drawBox(box, w);
            } else remove(boxes.remove(id));
            if (w.kind() == ScreenWidget.Kind.FILL && (holes || boxParts.containsKey(id))) {
                var parts = boxParts.computeIfAbsent(id, unused -> new java.util.ArrayList<>());
                syncParts(parts, boxPieces(w), (d, r) -> drawPiece(d, w, r, w.restingFill()));
                if (parts.isEmpty()) boxParts.remove(id);
            }
            Display icon = icons.get(id);
            if (icon != null) {
                ScreenWidget positioned = carriedIcon(w) ? atPointer(w) : w;
                if (icon instanceof TextDisplay text) placeSpriteIcon(text, positioned, iconGlyph(w));
                else if (icon instanceof org.bukkit.entity.ItemDisplay item) placeIcon(item, positioned);
            }
            if (w.kind() == ScreenWidget.Kind.MAP && mapFrames.containsKey(id)) {
                if (!w.mapGrid().equals(old.mapGrid())) {
                    mapFrames.remove(id).remove();
                    senders.remove(id);
                    if (!showMap(w)) displays.put(id, entities.text(player, panelLocation(), d -> placeContent(d, w)));
                } else {
                    senders.get(id).stage(mapTiles(w));
                    flushMaps();
                }
            }
        }

        /** Piece zero is the main display. Keep the remaining displays while a map cut moves. */
        private void syncParts(List<TextDisplay> parts, List<double[]> pieces,
                               java.util.function.BiConsumer<TextDisplay, double[]> place) {
            int needed = Math.max(0, pieces.size() - 1);
            while (parts.size() > needed) remove(parts.removeLast());
            for (int i = 0; i < needed; i++) {
                double[] rect = pieces.get(i + 1);
                if (i < parts.size()) place.accept(parts.get(i), rect);
                else parts.add(entities.text(player, panelLocation(), d -> { common(d); place.accept(d, rect); }));
            }
        }

        private void remove(Entity display) {
            if (display != null) entities.remove(display);
        }

        private void removeWidget(String id) {
            remove(displays.remove(id));
            remove(boxes.remove(id));
            remove(icons.remove(id));
            var parts = boxParts.remove(id);
            if (parts != null) parts.forEach(this::remove);
            var handle = mapFrames.remove(id);
            if (handle != null) handle.remove();
            senders.remove(id);
        }

        @Override public void setMap(String widgetId, byte[] colours) {
            ScreenWidget widget = widgets.get(widgetId);
            if (widget == null || !open || widget.kind() != ScreenWidget.Kind.MAP || colours == null) return;
            ScreenWidget.MapGrid grid = widget.mapGrid();
            if (colours.length != grid.pixelWidth() * grid.pixelHeight())
                throw new IllegalArgumentException("Map " + widgetId + " needs " + grid.pixelWidth() + "x" + grid.pixelHeight() + " pixels, got " + colours.length);
            mapPixels.put(widgetId, colours);
            ScreenMapFrames.Handle handle = mapFrames.get(widgetId);
            if (handle == null) return; // placeholder, or visuals not built yet (they use the stored pixels)
            List<byte[]> tiles = mapTiles(widget);
            ScreenMapSender sender = senders.get(widgetId);
            if (sender == null || sender.tiles() != tiles.size()) {
                for (int i = 0; i < tiles.size(); i++) handle.pixels(i, tiles.get(i));
                senders.put(widgetId, new ScreenMapSender(tiles));
                return;
            }
            // screen canvas: only the changed rectangle of each tile, within this viewer's budget per tick
            sender.stage(tiles);
            flushMaps();
        }

        @Override public boolean showsMap(String widgetId) { return mapFrames.containsKey(widgetId); }

        @Override public boolean trackPointer(String widgetId, boolean on) {
            if (widgetId == null || !open) return false;
            if (on) pointerWidgets.add(widgetId);
            else pointerWidgets.remove(widgetId);
            if (on) wantTick(this);
            return true;
        }

        @Override public boolean trackPress(boolean on) {
            if (!open) return false;
            if (on && press == null) press = new ScreenPress(Vystorm.vystorm_core.screen.Screens.PRESS_RELEASE_MILLIS);
            else if (!on && press != null) {
                ScreenPress was = press;
                press = null;
                if (was.end()) deliver(new ScreenInput.Press(true, false));   // a hold that was down ends with "up"
            }
            return true;
        }

        @Override public void setEnabled(String widgetId, boolean enabled) {
            ScreenWidget widget = widgets.get(widgetId);
            if (widget == null || !open) return;
            ScreenWidget changed = widget.withEnabled(enabled);
            if (widget.equals(changed)) return;
            if (changed.clickable() != widget.clickable()) flip.reset();
            widgets.put(widgetId, changed);
            draw(changed);
        }
    }
}
