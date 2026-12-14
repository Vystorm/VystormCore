package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.screen.MenuBridge;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Menu bridges (0.87.0): registry order, failures, release, tile changes and that bridged menus never combine. */
class MenuBridgeTest {
    final List<Plugin> owners = new ArrayList<>();
    final Player player = mock(Player.class);
    final InventoryView view = mock(InventoryView.class);
    final Inventory top = mock(Inventory.class);
    final Plugin foreign = plugin("SomeShop");

    static final class ShopHolder implements InventoryHolder {
        public Inventory getInventory() { return null; }
    }

    Plugin plugin(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(true);
        owners.add(plugin);
        return plugin;
    }

    @AfterEach void release() { owners.forEach(InventoryScreens::releaseOwner); }

    @Test void givenBridgedMenu_whenCombinedAsked_thenNeverShowsPlayerInventory() {
        assertFalse(InventoryScreens.combined(false, false, true, true));
        assertFalse(InventoryScreens.combined(true, false, true, true));
        assertTrue(InventoryScreens.combined(false, false, true, false));
    }

    @Test void givenHolders_whenAskedWhoHolds_thenPlayerWindowsAreMenusAndWorldContainersStay() {
        assertEquals(InventoryScreens.Held.PLAYER, InventoryScreens.held(player), "Heroes attribute window: player as holder");
        assertEquals(InventoryScreens.Held.WORLD, InventoryScreens.held(mock(org.bukkit.block.Chest.class)));
        assertEquals(InventoryScreens.Held.WORLD, InventoryScreens.held(mock(org.bukkit.block.Barrel.class)));
        assertEquals(InventoryScreens.Held.WORLD, InventoryScreens.held(mock(org.bukkit.block.DoubleChest.class)));
        assertEquals(InventoryScreens.Held.WORLD, InventoryScreens.held(mock(org.bukkit.entity.minecart.StorageMinecart.class)));
        assertEquals(InventoryScreens.Held.WORLD, InventoryScreens.held(mock(org.bukkit.entity.Llama.class)));
        assertEquals(InventoryScreens.Held.MENU, InventoryScreens.held(new ShopHolder()));
        assertEquals(InventoryScreens.Held.MENU, InventoryScreens.held(null));
    }

    @Test void givenBridgedMenu_whenFooterDrawn_thenItDoesNotSaySneakLeaves() {
        assertEquals("screen.inventory.bridged-hint", InventoryScreens.hintKey(true), "sneak is the shift key there");
        assertEquals("screen.inventory.hint", InventoryScreens.hintKey(false));
    }

    @Test void givenTwoBridges_whenMenuOpens_thenFirstAcceptingWinsAndSeesHolderClass() {
        when(top.getHolder()).thenReturn(new ShopHolder());
        Plugin bridgeOwner = plugin("Bridge");
        List<String> seen = new ArrayList<>();
        MenuBridge declines = menu -> { seen.add("first " + menu.holderClass()); return false; };
        MenuBridge takes = menu -> { seen.add("second " + menu.owner().getName()); return true; };
        InventoryScreens.addBridge(bridgeOwner, declines);
        InventoryScreens.addBridge(bridgeOwner, takes);
        InventoryScreens.addBridge(bridgeOwner, takes);   // the same twice counts once
        var bridged = InventoryScreens.bridged(foreign, player, view, top);
        assertNotNull(bridged);
        assertSame(takes, bridged.bridge());
        assertEquals(List.of("first " + ShopHolder.class.getName(), "second SomeShop"), seen);
    }

    @Test void givenFailingOrDisabledBridge_whenMenuOpens_thenItIsSkipped() {
        Plugin broken = plugin("Broken"), off = plugin("Off"), good = plugin("Good");
        when(off.isEnabled()).thenReturn(false);
        InventoryScreens.addBridge(broken, menu -> { throw new IllegalStateException("boom"); });
        InventoryScreens.addBridge(off, menu -> true);
        MenuBridge takes = menu -> true;
        InventoryScreens.addBridge(good, takes);
        assertSame(takes, InventoryScreens.bridged(foreign, player, view, top).bridge());
        assertEquals("", InventoryScreens.bridged(foreign, player, view, top).menu().holderClass(), "no holder: empty name");
    }

    @Test void givenOwnerDisabled_whenReleased_thenItsBridgesAreGone() {
        Plugin bridgeOwner = plugin("Bridge");
        MenuBridge takes = menu -> true;
        InventoryScreens.addBridge(bridgeOwner, takes);
        assertNotNull(InventoryScreens.bridged(foreign, player, view, top));
        InventoryScreens.releaseOwner(bridgeOwner);
        assertNull(InventoryScreens.bridged(foreign, player, view, top));
        InventoryScreens.addBridge(bridgeOwner, takes);
        InventoryScreens.removeBridge(bridgeOwner, takes);
        assertNull(InventoryScreens.bridged(foreign, player, view, top));
    }

    ItemStack named(Material type, String name) {
        ItemStack item = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        when(item.getType()).thenReturn(type);
        when(item.getAmount()).thenReturn(1);
        when(item.getItemMeta()).thenReturn(meta);
        when(meta.hasDisplayName()).thenReturn(true);
        when(meta.displayName()).thenReturn(Component.text(name));
        when(meta.getDisplayName()).thenReturn(name);
        return item;
    }

    InventoryScreenLayout.Slot base(int index, Material type, String name) {
        return new InventoryScreenLayout.Slot(index, named(type, name), Component.text(name), List.of(), 1, false);
    }

    @Test void givenBridgeTiles_whenSlotsDrawn_thenRenamedHiddenOrKeptOnFailure() {
        var menu = new MenuBridge.Menu(foreign, player, view, top, "");
        MenuBridge bridge = new MenuBridge() {
            public boolean accepts(MenuBridge.Menu m) { return true; }
            public MenuBridge.Tile tile(MenuBridge.Menu m, int slot, ItemStack item, MenuBridge.Tile tile) {
                if (slot == 0) return tile.withName(Component.text("Next page"));
                if (slot == 1) return tile.hide();
                throw new IllegalStateException("broken adapter");
            }
            public Component title(MenuBridge.Menu m, Component title) { return Component.text("Shop"); }
        };
        var bridged = new InventoryScreens.Bridged(bridge, menu);
        var next = InventoryScreens.bridgedTile(bridged, 0, named(Material.ARROW, ">>"), base(0, Material.ARROW, ">>"));
        assertEquals(Component.text("Next page"), next.name());
        assertFalse(next.empty());
        assertTrue(InventoryScreens.bridgedTile(bridged, 1, named(Material.BLACK_STAINED_GLASS_PANE, "x"), base(1, Material.BLACK_STAINED_GLASS_PANE, "x")).empty());
        var kept = InventoryScreens.bridgedTile(bridged, 2, named(Material.DIAMOND, "Diamond"), base(2, Material.DIAMOND, "Diamond"));
        assertEquals(Component.text("Diamond"), kept.name());
        assertTrue(InventoryScreens.bridgedTile(bridged, 3, null, new InventoryScreenLayout.Slot(3, null, Component.empty(), List.of(), 0, false)).empty(), "empty slots never reach the bridge");
        assertEquals(Component.text("Shop"), InventoryScreens.bridgedTitle(bridged, Component.text("Chest")));
    }
}
