package Vystorm.vystorm_core.screen;

import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.Objects;
import java.util.Optional;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Vystorm Screens (since 0.57.0, capability {@code screens}): clickable screens in the player's view without a client
 * mod. PINNED screens stay fixed on the monitor and show a mouse pointer that follows the head (needs Core's resource
 * pack); FLOATING screens float in front of the player and use the crosshair as cursor. Free for every plugin.
 * All methods on the server thread.
 *
 * <pre>{@code
 * Screens screens = Screens.of(this);
 * ScreenLayout layout = new ScreenLayout(0.9, 0.55, List.of(ScreenWidget.button("ok", 0.3, 0.4, 0.3, 0.08, "OK")));
 * screens.open(player, ScreenSpec.builder("myplugin:hello", layout)
 *     .onInput((session, input) -> { if (input instanceof ScreenInput.Click c && "ok".equals(c.widgetId())) session.close(); })
 *     .fallback(p -> p.sendMessage("Hello"))
 *     .build());
 * }</pre>
 * <p>Preferred access: {@code api.gui().screens()}.
 */
public final class Screens {
    /**
     * Map bytes Core sends to one viewer per server tick for {@link ScreenSession#setMap} updates (64 KiB = four full
     * tiles, before compression); a patch larger than what is left waits for the next tick, but every tick sends at
     * least one. The first picture of a map widget when the screen opens is not limited.
     */
    public static final int MAP_BYTES_PER_TICK = 64 * 1024;
    /**
     * A held right button repeats "use" every 4 client ticks (200 ms; Minecraft {@code rightClickDelay}); after this
     * long without a repeat Core reports {@link ScreenInput.Press} up: one repeat may arrive up to 150 ms late.
     */
    public static final long PRESS_RELEASE_MILLIS = 350;

    /** Open the provider's terminal or hand over to its native chest. Server thread only. */
    public static void openTerminal(Plugin owner, Player p, StorageTerminal spec) {
        var service = Vystorm.vystorm_core.screen.internal.InventoryScreens.active();
        try {
            if (service != null) service.openTerminal(owner,p,spec);
            else spec.actions().chest(p);
        } catch (RuntimeException | LinkageError failure) {
            Vystorm.vystorm_core.lifecycle.ProviderFailures.report("StorageTerminal",owner.getName(),"open",failure);
        }
    }

    public static void refreshTerminal(Plugin owner, Player p) {
        var service = Vystorm.vystorm_core.screen.internal.InventoryScreens.active();
        if (service != null) service.refreshTerminal(owner,p);
    }

    public static Optional<org.bukkit.inventory.Inventory> terminalGrid(Plugin owner, Player p) {
        var service = Vystorm.vystorm_core.screen.internal.InventoryScreens.active();
        return service == null ? Optional.empty() : service.terminalGrid(owner,p);
    }

    private final Plugin owner;

    private Screens(Plugin owner) { this.owner = Objects.requireNonNull(owner, "owner"); }

    public static Screens of(Plugin owner) { return new Screens(owner); }

    public ScreenOpenResult open(Player player, ScreenSpec spec) { return ScreenRuntime.get().open(owner, player, spec); }

    /**
     * Opens a screen the player can return to (since 0.61.0). When a screen is closed by code and another opens right
     * after it, the closed one becomes the parent: Core shows a Back button on the new screen and {@code reopen} is
     * called to show the parent again. {@code key} names the place; opening the same key again shortens the history.
     * Closing a screen by hand ends the history.
     */
    public ScreenOpenResult open(Player player, ScreenSpec spec, String key, java.util.function.Consumer<Player> reopen) {
        return ScreenRuntime.get().open(owner, player, spec, new ScreenRuntime.Origin(key, reopen, true));
    }

    /** Suppress the equipment sidebar for this inventory. Server thread. @since 0.79.0 */
    public static void hideSidebar(org.bukkit.inventory.Inventory inventory) { Vystorm.vystorm_core.screen.internal.InventoryScreens.hideSidebar(inventory); }

    /**
     * Keeps this inventory in its native container UI. Call before opening a menu that needs
     * native gestures such as drag distribution. Available since 0.61.0.
     */
    public static void keepAsChest(org.bukkit.inventory.Inventory inventory) { Vystorm.vystorm_core.screen.internal.InventoryScreens.keepAsChest(inventory); }

    /**
     * Shows chest menus of plugins that do not use Core as Vystorm Screens (since 0.87.0, capability
     * {@code screen-bridge}); see {@link MenuBridge}. Bridges are asked in the order they were added; a plugin's bridges
     * are removed when it is disabled. Server thread.
     */
    public static void bridge(Plugin owner, MenuBridge bridge) { Vystorm.vystorm_core.screen.internal.InventoryScreens.addBridge(owner, bridge); }

    /** Removes a bridge added with {@link #bridge} (since 0.87.0). Server thread. */
    public static void unbridge(Plugin owner, MenuBridge bridge) { Vystorm.vystorm_core.screen.internal.InventoryScreens.removeBridge(owner, bridge); }

    /**
     * A Vystorm menu add-on shows {@code adapter.plugin()}'s chest menus as screens (since 0.90.0, capability
     * {@code menu-addons}). Core then does the rest for the add-on: when the target is missing it writes one console
     * line and disables the add-on; otherwise it saves the add-on's default config.yml (keys {@code enabled},
     * {@code exclude-titles}, {@code chest-for-input-windows}, {@code input-window-titles}, {@code format-text},
     * {@code tooltip-details}, {@code learn-storage-menus}, {@code log-decisions}), takes over the matching settings
     * of VystormScreensBridge 1.0.0 once, lists the file in the config editor, answers the add-on's plugin.yml
     * commands ({@code status|reload|forget}) and registers a bridge that judges only that target. Core's general menu
     * bridge leaves the target alone while the add-on is enabled. Released with the add-on. Server thread.
     */
    public static void chestAdapter(Plugin addon, Vystorm.vystorm_core.screen.menus.ChestAdapter adapter) {
        java.util.Objects.requireNonNull(addon, "addon");
        java.util.Objects.requireNonNull(adapter, "adapter");
        Vystorm.vystorm_core.screen.menus.MenuAddonsRuntime.chestAdapter(addon, adapter);
    }

    /**
     * A Vystorm menu add-on adds a menu for a plugin that only has commands (since 0.90.0). Core checks that the
     * target is enabled (else one console line and the add-on is disabled), saves the add-on's default config.yml
     * ({@code enabled}, {@code own-windows}, {@code namespaced-commands}, {@code log-commands}), takes over the
     * settings of VystormScreensBridge 1.0.0 once, registers the panel {@code menu-<key>} with an entry in Core's main
     * menu, and answers the add-on's plugin.yml command {@code menu.command()} ({@code /<command> [admin]},
     * {@code /<command> reload}). Texts: the add-on's bundle ({@code cmd.<key>.*}), shared texts from Core.
     * {@code sources}: live options for {@code Param.list} by name; Core has {@code worlds} and {@code mobs}. Released
     * with the add-on. Server thread.
     */
    public static void commandMenu(Plugin addon, Vystorm.vystorm_core.screen.menus.CommandMenu menu,
                                   java.util.Map<String, Vystorm.vystorm_core.screen.menus.MenuSource> sources) {
        java.util.Objects.requireNonNull(addon, "addon");
        java.util.Objects.requireNonNull(menu, "menu");
        Vystorm.vystorm_core.screen.menus.MenuAddonsRuntime.commandMenu(addon, menu, sources == null ? java.util.Map.of() : sources);
    }

    /** Reads a menu add-on's config.yml again (since 0.90.0); its reload command and the config editor call this. */
    public static void reloadMenuAddon(Plugin addon) { Vystorm.vystorm_core.screen.menus.MenuAddonsRuntime.reloadAddon(addon); }

    /**
     * The map colour table (since 0.72.0, capability {@code map-palette}), the same on every server: see {@link MapColors}.
     * Preferred access: {@code api.gui().screens().mapColors()}.
     */
    public static MapColors mapColors() { return MapColors.table(); }

    /**
     * Opens an HTML screen (since 0.90.0, capability {@code screen-html}): the document is rendered off the server
     * thread and shown on the screen's map canvas; see {@link HtmlScreen}. Player's thread.
     */
    public static HtmlScreenHandle openHtml(Plugin owner, Player player, HtmlScreen screen) {
        return Vystorm.vystorm_core.screen.html.internal.HtmlScreens.open(owner, player, screen);
    }

    /** Goes back to the screen the player came from; false when there is none (since 0.61.0). */
    public boolean back(Player player) { return ScreenRuntime.get().back(player); }

    /** True when {@link #back} would lead somewhere (since 0.61.0). */
    public boolean hasBack(Player player) { return ScreenRuntime.get().hasBack(player); }

    public void close(Player player) { ScreenRuntime.get().close(player, ScreenInput.Reason.PLUGIN); }

    public Optional<ScreenSession> session(Player player) { return ScreenRuntime.get().session(player); }

    /**
     * The player's display settings ({@code /screen settings}) for sizing layouts: size them from {@link ScreenProfile#viewWidth()}.
     * Since 0.88.4 the field of view is always the 70 degrees layouts are made for; Core scales a pinned screen to the
     * player's real field of view when it is drawn, so a menu looks the same at 30 or 110 degrees and never runs out of the
     * view. Aspect ratio and size are the player's own.
     */
    public ScreenProfile profile(Player player) {
        ScreenProfile own = Vystorm.vystorm_core.screen.internal.ScreenProfiles.load(player);
        return own == null ? null : own.withFov(ScreenProfile.DEFAULT.fov());
    }

    /** The player's display settings as he set them, with his real field of view (since 0.88.4; for settings screens). */
    public ScreenProfile displaySettings(Player player) { return Vystorm.vystorm_core.screen.internal.ScreenProfiles.load(player); }

    /** Stores new display settings for the player. */
    public void saveProfile(Player player, ScreenProfile profile) { Vystorm.vystorm_core.screen.internal.ScreenProfiles.save(player, profile); }
}
