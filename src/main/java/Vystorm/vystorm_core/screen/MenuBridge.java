package Vystorm.vystorm_core.screen;

import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Shader menus for chest menus of plugins that do not use Vystorm Core (since 0.87.0, capability
 * {@code screen-bridge}). Core already shows chest menus of plugins that depend on it as Vystorm Screens; a bridge
 * extends this to any other plugin. Register one with {@code api.gui().screens().bridge(plugin, bridge)}.
 *
 * <p>How it works: the foreign plugin opens its chest as always. When Core sees the open (the opening plugin found on
 * the call stack does not depend on Core and is not excluded in {@code screens.inventories-exclude} or
 * {@code screens.off}), it asks the registered bridges in order; the first whose {@link #accepts} returns true wins.
 * The real chest then stays open on the server, only hidden from the client, and the screen shows its tiles. Every
 * click on a tile is handed to the server as a real {@code InventoryClickEvent} on the open view (left, right, and
 * shift while the player sneaks), so the foreign plugin handles it exactly as before, opens its next page or closes.
 *
 * <p>Safety: bridged menus never show the player's inventory and never move items themselves. A click that the
 * foreign plugin does NOT cancel and that would move an item is not carried out: Core opens the real chest instead
 * and tells the bridge ({@link #handedOver}); the player then clicks again in the chest. No drags, number keys,
 * double clicks or carried cursor stacks exist on a bridged screen. Players without Core's resource pack, in
 * classic mode, or with screens switched off keep the chest. All methods are called on the server thread; an
 * exception in a bridge is logged once and the menu stays a chest.
 */
public interface MenuBridge {
    /**
     * An open container menu of another plugin.
     *
     * @param owner       the plugin whose code opened the menu (first plugin on the call stack)
     * @param player      the viewer
     * @param view        the open view (title and both inventories)
     * @param top         its top inventory
     * @param holderClass the class name of the top inventory's holder, or {@code ""} when it has none
     */
    record Menu(Plugin owner, Player player, InventoryView view, Inventory top, String holderClass) {
        public Menu {
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(top, "top");
            holderClass = holderClass == null ? "" : holderClass;
        }
    }

    /**
     * How one tile of a bridged menu is drawn. {@code hidden} drops it like an unnamed glass pane (filler); the slot
     * is then not clickable. {@code lore} may be empty, never null.
     */
    record Tile(Component name, List<Component> lore, boolean hidden) {
        public Tile {
            Objects.requireNonNull(name, "name");
            lore = lore == null ? List.of() : List.copyOf(lore);
        }

        public Tile withName(Component name) { return new Tile(name, lore, hidden); }

        public Tile hide() { return new Tile(name, lore, true); }
    }

    /** Why a bridged screen gave way to the real chest. */
    enum HandOver {
        /** The foreign plugin left an item-moving click uncancelled (a storage or input slot). */
        UNCANCELLED_CLICK,
        /** The player pressed the screen's Chest button. */
        CHEST_BUTTON
    }

    /** True to show this menu as a Vystorm Screen. Called once per opened menu, also for the next page of a menu. */
    boolean accepts(Menu menu);

    /** The title shown on the screen; {@code title} is the chest's own title. */
    default Component title(Menu menu, Component title) { return title; }

    /**
     * The tile for a non-empty slot of the top inventory; {@code tile} is Core's default (item name and lore, unnamed
     * glass panes hidden). Return it unchanged, renamed (a paging arrow as "Next page") or hidden.
     */
    default Tile tile(Menu menu, int slot, ItemStack item, Tile tile) { return tile; }

    /** The screen gave way to the real chest; a bridge can remember menus that are storage and skip them next time. */
    default void handedOver(Menu menu, HandOver reason) { }
}
