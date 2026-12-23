package Vystorm.vystorm_core.screen;

import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import java.util.Objects;
import java.util.Optional;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Manager view of {@link Screens}, reached through {@code api.gui().screens()}.
 * <p>
 * Every method has a default body that delegates to the static method of the same name, so behaviour, thread
 * rules and failure handling are the ones documented on {@link Screens}. An own implementation of the owning
 * manager may return a replacement that overrides single methods (tests, special servers).
 *
 * @since 0.64.0
 */
public interface ScreensInterface {
    /** The delegating default. Plugins use {@code api.gui().screens()}. */
    ScreensInterface DEFAULT = new ScreensInterface() {};

    default void openTerminal(Plugin owner, Player p, StorageTerminal spec) { Screens.openTerminal(owner,p,spec); }

    default void refreshTerminal(Plugin owner, Player p) { Screens.refreshTerminal(owner,p); }

    default Optional<org.bukkit.inventory.Inventory> terminalGrid(Plugin owner, Player p) { return Screens.terminalGrid(owner,p); }

    /** See {@link Screens#of}. */
    default Screens of(Plugin owner) { return Screens.of(owner); }

    /** Suppress the equipment sidebar for this inventory. Server thread. @since 0.79.0 */
    default void hideSidebar(org.bukkit.inventory.Inventory inventory) { Screens.hideSidebar(inventory); }

    /**
     * Keeps this inventory in its native container UI. Call before opening a menu that needs
     * native gestures such as drag distribution. Available since 0.61.0.
     */
    default void keepAsChest(org.bukkit.inventory.Inventory inventory) { Screens.keepAsChest(inventory); }

    /**
     * Shows chest menus of plugins that do not use Core as Vystorm Screens: see {@link MenuBridge} and
     * {@link Screens#bridge}. Server thread. @since 0.87.0
     */
    default void bridge(Plugin owner, MenuBridge bridge) { Screens.bridge(owner, bridge); }

    /** Removes a bridge added with {@link #bridge}. Server thread. @since 0.87.0 */
    default void unbridge(Plugin owner, MenuBridge bridge) { Screens.unbridge(owner, bridge); }

    /** A menu add-on shows a plugin's chest menus as screens; see {@link Screens#chestAdapter}. Server thread. @since 0.90.0 */
    default void chestAdapter(Plugin addon, Vystorm.vystorm_core.screen.menus.ChestAdapter adapter) { Screens.chestAdapter(addon, adapter); }

    /** A menu add-on adds a menu for a command-only plugin; see {@link Screens#commandMenu}. Server thread. @since 0.90.0 */
    default void commandMenu(Plugin addon, Vystorm.vystorm_core.screen.menus.CommandMenu menu,
                             java.util.Map<String, Vystorm.vystorm_core.screen.menus.MenuSource> sources) {
        Screens.commandMenu(addon, menu, sources);
    }

    /** Reads a menu add-on's config.yml again; see {@link Screens#reloadMenuAddon}. @since 0.90.0 */
    default void reloadMenuAddon(Plugin addon) { Screens.reloadMenuAddon(addon); }

    /**
     * The map colour table (since 0.72.0, capability {@code map-palette}): RGB per map colour byte, the nearest byte for an RGB
     * colour and the 244 visible colours in picker order, the same on every server. Replaces
     * {@code MapPalette.getColor}/{@code matchColor}. Any thread.
     */
    default MapColors mapColors() { return Screens.mapColors(); }

    /** See {@link Screens#openHtml}. @since 0.90.0 */
    default HtmlScreenHandle openHtml(Plugin owner, Player player, HtmlScreen screen) { return Screens.openHtml(owner, player, screen); }
}
