package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.screen.DockLine;
import Vystorm.vystorm_core.screen.DockSide;
import Vystorm.vystorm_core.screen.DockTarget;
import Vystorm.vystorm_core.screen.DockTile;
import Vystorm.vystorm_core.screen.DockView;
import Vystorm.vystorm_core.screen.HudCard;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * The HUD dock of every player (since 0.82.0): one WHITE boss bar per player whose title holds the right dock (with
 * the HUD corner card of {@code Huds.show} on top), the target view and the left dock (see {@link DockGlyphs}). Every
 * second tick it redraws what changed and sends the title only when it differs. Server thread only.
 */
public final class DockRuntime implements Listener {
    private static DockRuntime instance;

    private final Plugin core;
    private final Predicate<Player> packApplied;
    private final DockModel<Function<Player, DockView>> model;
    private final Map<UUID, PlayerDock> players = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    private final Set<String> failed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile long tick;
    private long seenRevision;
    /** Hands each player's dock to his thread (Folia); null in tests. */
    private Vystorm.vystorm_core.schedule.TaskGroup tasks;
    /** Pixel offsets of the right dock (below the status effect icons it moves further down), the left dock. */
    private final int rightTop, leftTop, capacity;
    /** True while the player has a Core screen or panel open: the dock would draw over its buttons. */
    private Predicate<Player> screenOpen = p -> false;

    private static final class PlayerDock {
        final BossBar bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS);
        boolean shown, stale = true;
        Component last;
        final Map<String, DockView> views = new HashMap<>();
        final Map<String, Long> due = new HashMap<>();
        final Set<String> dirty = java.util.concurrent.ConcurrentHashMap.newKeySet();
        Plugin cardOwner; HudCard card; long cardUntil;
        Plugin targetOwner; DockTarget target; long targetUntil;
        int effectsTop = -1;
        boolean covered;
    }

    private DockRuntime(Plugin core, Predicate<Player> packApplied, DockModel.Store store, int rightTop, int leftTop, int capacity) {
        this.core = core;
        this.packApplied = packApplied == null ? p -> true : packApplied;
        this.model = new DockModel<>(store);
        this.rightTop = rightTop;
        this.leftTop = leftTop;
        this.capacity = capacity;
    }

    public static void install(Plugin core, Predicate<Player> packApplied) {
        var config = core.getConfig();
        int rightTop = Math.clamp(config.getInt("hud-dock.right-top", 0), 0, 200);
        int leftTop = Math.clamp(config.getInt("hud-dock.left-top", 40), 0, 200);
        int capacity = Math.clamp(config.getInt("hud-dock.slots", 8), 1, DockTile.MAX_SLOTS * 2);
        DockModel.Store store = new DockModel.Store() {
            public String load(UUID id) {
                Player p = Bukkit.getPlayer(id);
                return p == null ? "" : Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.text(core, p, "hud-dock", "");
            }
            public void save(UUID id, String text) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.setText(core, p, "hud-dock", text);
            }
        };
        instance = new DockRuntime(core, packApplied, store, rightTop, leftTop, capacity);
        Bukkit.getPluginManager().registerEvents(instance, core);
        instance.tasks = Vystorm.vystorm_core.schedule.TaskGroup.of(core, "dock");
        instance.tasks.timer(2L, 2L, instance::tick);
    }

    /** Hides the dock of a player while the predicate holds (a Core screen/panel is open) and restores it afterwards. */
    public void hideWhile(Predicate<Player> screenOpen) { this.screenOpen = screenOpen == null ? p -> false : screenOpen; }

    boolean covered(Player player) {
        try { return screenOpen.test(player); } catch (RuntimeException failure) { return false; }
    }

    public static DockRuntime get() {
        if (instance == null) throw new IllegalStateException("Vystorm Core HUD dock is not running");
        return instance;
    }

    /** Null before Core enabled the dock (tests, older start order). */
    public static DockRuntime orNull() { return instance; }

    public static String key(Plugin owner, String id) { return DockModel.key(owner.getName(), id); }

    // ---- tiles ----

    public String register(Plugin owner, DockTile tile, Function<Player, DockView> render) {
        if (!owner.isEnabled()) throw new IllegalStateException("Disabled dock tile owner");
        String key = model.register(owner.getName(), tile, java.util.Objects.requireNonNull(render, "render"));
        failed.remove(key);
        for (PlayerDock dock : players.values()) { dock.views.remove(key); dock.stale = true; }
        return key;
    }

    public boolean unregister(Plugin owner, String id) {
        boolean removed = model.unregister(owner.getName(), id);
        if (removed) players.values().forEach(d -> d.stale = true);
        return removed;
    }

    public void update(Plugin owner, Player player, String id) {
        PlayerDock dock = players.get(player.getUniqueId());
        if (dock != null) dock.dirty.add(key(owner, id));
    }

    public void updateAll(Plugin owner, String id) {
        String key = key(owner, id);
        for (PlayerDock dock : players.values()) dock.dirty.add(key);
    }

    // ---- pins ----

    public boolean pinned(Player player, String key) { return model.pinned(player.getUniqueId(), key); }

    public void pin(Player player, String key) { model.pin(player.getUniqueId(), key); dock(player).stale = true; }

    public void unpin(Player player, String key) { model.unpin(player.getUniqueId(), key); dock(player).stale = true; }

    public boolean toggle(Player player, String key) {
        boolean now = model.toggle(player.getUniqueId(), key);
        dock(player).stale = true;
        return now;
    }

    public DockSide flip(Player player, String key) {
        DockSide side = model.flip(player.getUniqueId(), key);
        dock(player).stale = true;
        return side;
    }

    public DockSide side(Player player, String key) { return model.side(player.getUniqueId(), key); }

    /** Tiles with an enabled owner, for the hub's HUD tab. */
    public List<DockModel.Tile<Function<Player, DockView>>> tiles() {
        List<DockModel.Tile<Function<Player, DockView>>> out = new ArrayList<>();
        for (var t : model.tiles()) {
            Plugin owner = Bukkit.getPluginManager().getPlugin(t.owner());
            if (owner != null && owner.isEnabled()) out.add(t);
        }
        return out;
    }

    /** Hub: whether the player has a HUD tab (pack applied and tiles registered). */
    public static boolean offers(Player player) {
        DockRuntime runtime = instance;
        return runtime != null && player != null && runtime.visible(player) && !runtime.tiles().isEmpty();
    }

    /** Hub: null when the tab offers no tile (or the dock is not drawn for the player), else whether all its tiles are pinned. */
    public static Boolean linkedState(Player player, String hubTab) {
        DockRuntime runtime = instance;
        if (runtime == null || player == null || !runtime.visible(player)) return null;
        var linked = runtime.model.linked(hubTab);
        if (linked.isEmpty()) return null;
        for (var t : linked) if (!runtime.model.pinned(player.getUniqueId(), t.key())) return false;
        return true;
    }

    /** Hub pin/X: pins every tile of the tab, or removes them when all are pinned. */
    public static void toggleLinked(Player player, String hubTab) {
        DockRuntime runtime = instance;
        Boolean state = linkedState(player, hubTab);
        if (runtime == null || state == null) return;
        for (var t : runtime.model.linked(hubTab)) {
            if (state) runtime.unpin(player, t.key());
            else if (!runtime.model.pinned(player.getUniqueId(), t.key())) runtime.pin(player, t.key());
        }
    }

    // ---- card and target ----

    public void card(Plugin owner, Player player, HudCard card, int ticks) {
        PlayerDock dock = dock(player);
        dock.cardOwner = owner;
        dock.card = card;
        dock.cardUntil = ticks > 0 ? tick + ticks : Long.MAX_VALUE;
        dock.stale = true;
        if (packApplied.test(player) && !covered(player)) render(player, dock);   // at once, like the old window
    }

    public void hideCard(Plugin owner, Player player) {
        PlayerDock dock = players.get(player.getUniqueId());
        if (dock == null || dock.cardOwner != owner || dock.card == null) return;
        dock.card = null;
        dock.cardOwner = null;
        dock.stale = true;
    }

    public void target(Plugin owner, Player player, DockTarget target, int ticks) {
        PlayerDock dock = dock(player);
        dock.targetOwner = owner;
        dock.target = target;
        dock.targetUntil = ticks > 0 ? tick + ticks : Long.MAX_VALUE;
        dock.stale = true;
    }

    /** Name, head (players) or spawn egg (mobs), health and armour of an entity. */
    public static DockTarget targetOf(org.bukkit.entity.LivingEntity entity) {
        double max = entity.getHealth();
        Double attributeMax = attribute(entity, "max_health", "generic.max_health");
        if (attributeMax != null) max = attributeMax;
        Double armor = attribute(entity, "armor", "generic.armor");
        String name;
        try { name = entity.getName(); } catch (RuntimeException failure) { name = entity.getType().name(); }
        Object icon = entity instanceof Player ? entity : entity.getType();
        return DockTarget.of(name, icon, entity.getHealth(), max, armor == null ? 0 : armor);
    }

    private static Double attribute(org.bukkit.entity.LivingEntity entity, String... keys) {
        for (String key : keys) {
            try {
                var attribute = org.bukkit.Registry.ATTRIBUTE.get(org.bukkit.NamespacedKey.minecraft(key));
                if (attribute == null) continue;
                var instance = entity.getAttribute(attribute);
                if (instance != null) return instance.getValue();
            } catch (RuntimeException | LinkageError olderApi) { }
        }
        return null;
    }

    public void clearTarget(Plugin owner, Player player) {
        PlayerDock dock = players.get(player.getUniqueId());
        if (dock == null || dock.targetOwner != owner || dock.target == null) return;
        dock.target = null;
        dock.targetOwner = null;
        dock.stale = true;
    }

    public boolean visible(Player player) {
        try { return packApplied.test(player); } catch (RuntimeException failure) { return false; }
    }

    private PlayerDock dock(Player player) { return players.computeIfAbsent(player.getUniqueId(), id -> new PlayerDock()); }

    // ---- drawing ----

    void tick() {
        tick += 2;
        boolean structure = model.revision() != seenRevision;
        seenRevision = model.revision();
        // Folia: this timer runs on the global region thread; each dock is drawn on its player's thread
        // (at once on Paper, Purpur and Spigot, where the main thread owns every player)
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (tasks == null) tickPlayer(player, structure);
            else tasks.runFor(player, () -> tickPlayer(player, structure));
        }
    }

    private void tickPlayer(Player player, boolean structure) {
        if (!player.isOnline()) return;
        PlayerDock dock = players.get(player.getUniqueId());
        if (dock == null) {
            if (model.empty()) return;
            dock = dock(player);
        }
        if (structure) dock.stale = true;
        if (!visible(player)) { hide(player, dock); dock.last = null; return; }
        boolean covered = covered(player);
        if (covered != dock.covered) { dock.covered = covered; dock.stale = true; }
        if (covered) { hide(player, dock); dock.last = null; return; }
        if (dock.card != null && tick >= dock.cardUntil) { dock.card = null; dock.cardOwner = null; dock.stale = true; }
        if (dock.target != null && tick >= dock.targetUntil) { dock.target = null; dock.targetOwner = null; dock.stale = true; }
        render(player, dock);
    }

    private void render(Player player, PlayerDock dock) {
        var order = model.order(player.getUniqueId());
        boolean changed = dock.stale;
        int effects = effectsTop(player);
        if (effects != dock.effectsTop) { dock.effectsTop = effects; changed = true; }
        for (var side : order.values()) {
            for (var t : side) {
                Long due = dock.due.get(t.key());
                boolean redraw = !dock.views.containsKey(t.key()) || dock.dirty.contains(t.key())
                        || (t.tile().refreshTicks() > 0 && (due == null || tick >= due));
                if (!redraw) continue;
                DockView view = draw(player, t);
                if (t.tile().refreshTicks() > 0) dock.due.put(t.key(), tick + t.tile().refreshTicks());
                if (!view.equals(dock.views.put(t.key(), view))) changed = true;
            }
        }
        dock.dirty.clear();
        if (!changed) return;
        dock.stale = false;

        List<DockGlyphs.Block> blocks = new ArrayList<>();
        int top = rightTop + Math.max(0, dock.effectsTop);
        int room = capacity;
        if (dock.card != null) {
            List<DockLine> lines = DockGlyphs.card(dock.card);
            int slots = (lines.size() + 1) / 2;
            blocks.add(DockGlyphs.blockFor(DockSide.RIGHT, top, slots, lines, dock.card.highlight()));
            top += slots * DockGlyphs.SLOT;
            room -= slots;
        }
        blocks.addAll(side(dock, order.get(DockSide.RIGHT), DockSide.RIGHT, top, room));
        if (dock.target != null) {
            String armor = Vystorm.vystorm_core.lang.Localization.get().core().plain(player, "hub.dock-armor");
            List<DockLine> lines = DockGlyphs.target(dock.target, armor == null || armor.isBlank() ? "Armor" : armor);
            blocks.add(new DockGlyphs.Block(DockSide.LEFT, 0, lines.size(), 0, lines, false));
        }
        blocks.addAll(side(dock, order.get(DockSide.LEFT), DockSide.LEFT, leftTop, capacity));

        if (blocks.isEmpty()) { hide(player, dock); dock.last = null; return; }
        Component title = noShadow(DockGlyphs.title(blocks, DockRuntime::icon));
        if (!title.equals(dock.last)) {
            dock.bar.name(title);
            dock.last = title;
        }
        if (!dock.shown) { PlatformCompat.showBossBar(player, dock.bar); dock.shown = true; }
    }

    private List<DockGlyphs.Block> side(PlayerDock dock, List<DockModel.Tile<Function<Player, DockView>>> tiles, DockSide side, int top, int room) {
        List<DockLayout.Item> items = new ArrayList<>();
        Map<String, DockView> shown = new HashMap<>();
        for (var t : tiles) {
            DockView view = dock.views.get(t.key());
            if (view == null || view.isEmpty()) continue;
            items.add(new DockLayout.Item(t.key(), t.tile().slots()));
            shown.put(t.key(), view);
        }
        List<DockGlyphs.Block> out = new ArrayList<>();
        for (DockLayout.Placement p : DockLayout.place(items, room).placed()) {
            DockView view = shown.get(p.key());
            out.add(DockGlyphs.blockFor(side, top + p.slot() * DockGlyphs.SLOT, p.slots(), view.lines(), view.highlight()));
        }
        return out;
    }

    private DockView draw(Player player, DockModel.Tile<Function<Player, DockView>> t) {
        if (failed.contains(t.key())) return DockView.EMPTY;
        try {
            DockView view = t.extra().apply(player);
            return view == null ? DockView.EMPTY : view;
        } catch (RuntimeException | LinkageError failure) {
            failed.add(t.key());
            ProviderFailures.report("Dock", t.key(), "render", failure);
            return DockView.EMPTY;
        }
    }

    private void hide(Player player, PlayerDock dock) {
        if (dock.shown) { PlatformCompat.hideBossBar(player, dock.bar); dock.shown = false; }
    }

    /** Vanilla draws status effect icons at the top right: 26 px per row (beneficial, then harmful). */
    private static int effectsTop(Player player) {
        boolean good = false, bad = false;
        try {
            for (var effect : player.getActivePotionEffects()) {
                if (!effect.hasIcon()) continue;
                boolean beneficial;
                try { beneficial = effect.getType().getCategory() == org.bukkit.potion.PotionEffectTypeCategory.BENEFICIAL; }
                catch (LinkageError olderApi) { beneficial = false; }
                if (beneficial) good = true; else bad = true;
            }
        } catch (RuntimeException | LinkageError unknown) { return 0; }
        return bad ? 52 : good ? 26 : 0;
    }

    static Component icon(Object icon) {
        try {
            Material material = switch (icon) {
                case Material m -> m;
                case EntityType type -> Material.matchMaterial(type.name() + "_SPAWN_EGG");
                default -> null;
            };
            if (material != null) {
                ScreenSprites.Sprite sprite = ScreenSprites.of(material.name());
                return SpriteGlyphs.glyph(sprite.atlas(), sprite.sprite());
            }
            if (icon instanceof OfflinePlayer player) {
                String skin = null;
                try {
                    var url = player.getPlayerProfile().getTextures().getSkin();
                    skin = url == null ? null : url.toString();
                } catch (RuntimeException | LinkageError noProfile) { }
                return SpriteGlyphs.head(skin == null ? null : ScreenHeads.skin(player.getUniqueId(), player.getName(), skin));
            }
        } catch (RuntimeException | LinkageError olderApi) {
            return null;
        }
        return null;
    }

    private static Component noShadow(Component row) {
        try { return HudShadow.none(row); } catch (LinkageError olderApi) { return row; }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        players.remove(event.getPlayer().getUniqueId());
        model.forget(event.getPlayer().getUniqueId());
    }

    /** CoreLifecycle: a disabled plugin's tiles, card and target view go (pins stay saved). */
    public static void release(Plugin plugin) {
        DockRuntime runtime = instance;
        if (runtime == null || plugin == runtime.core) return;
        runtime.release0(plugin);
    }

    private void release0(Plugin plugin) {
        model.removeAll(plugin.getName());
        for (PlayerDock dock : players.values()) {
            if (dock.cardOwner == plugin) { dock.card = null; dock.cardOwner = null; dock.stale = true; }
            if (dock.targetOwner == plugin) { dock.target = null; dock.targetOwner = null; dock.stale = true; }
        }
    }
}
