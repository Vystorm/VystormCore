package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.hub.*;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubScreenTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false,true})
    void coreTabsOpenDirectoryEntriesAndPersonalSettings(boolean screen) {
        var api = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        var chest = mock(org.bukkit.inventory.Inventory.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getOpenInventory().getTopInventory()).thenReturn(chest);
        var menu = new Vystorm.vystorm_core._uiMethods.autoGui.MenuEntryView("bloodmoon:menu","Blood Moon",
                org.bukkit.Material.REDSTONE,"","");
        when(api.gui().menuEntries(player)).thenReturn(List.of(menu));
        when(api.lang().resolve(player,menu.title())).thenReturn(menu.title());
        try (var core = mockStatic(Vystorm.vystorm_core.main.class);
             var platform = mockStatic(Vystorm.vystorm_core.compat.PlatformCompat.class);
             var stacks = mockConstruction(org.bukkit.inventory.ItemStack.class)) {
            core.when(Vystorm.vystorm_core.main::getApi).thenReturn(api);
            platform.when(() -> Vystorm.vystorm_core.compat.PlatformCompat.createInventory(
                    any(org.bukkit.inventory.InventoryHolder.class),eq(27),nullable(Component.class))).thenAnswer(call -> {
                when(chest.getHolder()).thenReturn(call.getArgument(0));
                return chest;
            });
            HubScreen.open(player,null);
            var hub = (HubScreen) chest.getHolder();
            hub.screen(screen);
            assertTrue(hub.inventoryTab());
            assertTrue(hub.vanillaSidebar());
            hub.click(hub.cell(HubChestFallback.tabSlot(1)),ClickType.LEFT);
            var tile = screen ? hub.bodyCell(0) : hub.cell(HubChestFallback.bodySlot(0,0));
            assertEquals(Component.text("Blood Moon"),tile.label());
            hub.click(tile,ClickType.LEFT);
            verify(api.gui()).openMenu(player,menu.key());
            hub.click(hub.cell(HubChestFallback.tabSlot(2)),ClickType.LEFT);
            hub.click(screen ? hub.bodyCell(0) : hub.cell(HubChestFallback.bodySlot(0,0)),ClickType.LEFT);
            verify(api.settings()).openScope(player,Vystorm.vystorm_core._uiMethods.settings.SettingScope.PLAYER);
        }
    }
    @Test void emptyServerShowsCoreTab() {
        var tabs = HubScreen.tabs(new HubRegistry(), null);
        assertTrue(tabs.contains("vystorm_core:menu"));
        assertEquals(List.of("vystorm_core:inventory", "vystorm_core:menu", "vystorm_core:settings"), tabs);
    }
    @Test void fallbackChestHasDisjointSidebarBodyAndTabSlots() {
        Set<Integer> slots = new HashSet<>();
        for (int i=0; i<12; i++) assertTrue(slots.add(HubChestFallback.sidebarSlot(i)));
        for (int x=0; x<7; x++) {
            assertTrue(slots.add(HubChestFallback.tabSlot(x)));
            for (int y=0; y<5; y++) assertTrue(slots.add(HubChestFallback.bodySlot(x,y)));
        }
        assertEquals(54, slots.size());
        assertTrue(slots.stream().allMatch(i -> i>=0 && i<54));
    }
    @Test void sidebarClickUsesRenderedProviderAndRealCursor() {
        var registry = new HubRegistry();
        var owner = mock(org.bukkit.plugin.Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        var sidebar = mock(HubSidebar.class);
        var player = mock(Player.class);
        var slot = new SidebarSlot("ring", Component.text("Ring"), null, null);
        when(sidebar.slots(player)).thenReturn(List.of(slot));
        when(sidebar.click(player,"ring",null,ClickType.RIGHT)).thenReturn(new ClickResult(true,null));
        registry.sidebar(owner, sidebar);
        var view = SidebarView.read(registry, player);
        view.click(registry, player, 0, ClickType.RIGHT);
        verify(player).setItemOnCursor(null);
        registry.removeAll(owner);
        view.click(registry, player, 0, ClickType.RIGHT);
        verify(sidebar,times(1)).click(player,"ring",null,ClickType.RIGHT);
    }
}
