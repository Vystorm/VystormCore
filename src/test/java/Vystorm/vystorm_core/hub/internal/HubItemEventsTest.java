package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubItemEventsTest {
    final EventStageTesting bus = EventStageTesting.detached();
    final org.bukkit.plugin.Plugin core = EventStageTesting.plugin("Core");
    final API api = mock(API.class, RETURNS_DEEP_STUBS);
    final Player player = mock(Player.class, RETURNS_DEEP_STUBS);
    final ItemStack compass = mock(ItemStack.class, RETURNS_DEEP_STUBS);

    HubItemEventsTest() {
        when(api.priority()).thenReturn(bus.priority());
        new HubItemListener(core,api).registerHandlers();
        when(compass.getType()).thenReturn(Material.COMPASS);
        when(compass.hasItemMeta()).thenReturn(true);
        when(compass.getItemMeta().getPersistentDataContainer().has(HubItem.MARK,PersistentDataType.BYTE)).thenReturn(true);
    }

    @Test void cannotDropOrSwapToOffhand() {
        Item drop = mock(Item.class);
        when(drop.getItemStack()).thenReturn(compass);
        assertTrue(bus.fire(new PlayerDropItemEvent(player,drop)).isCancelled());
        assertTrue(bus.fire(new PlayerSwapHandItemsEvent(player,null,compass)).isCancelled());
    }

    @Test void dragWithMarkedCursorIsCancelled() {
        var event = mock(InventoryDragEvent.class);
        when(event.getOldCursor()).thenReturn(compass);
        bus.fire(event);
        verify(event).setCancelled(true);
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void deathKeepsOrdinaryDropsAndRemovesEveryMarkedCopy(boolean keep) {
        ItemStack ordinary = mock(ItemStack.class);
        List<ItemStack> drops = new ArrayList<>(List.of(compass,ordinary,compass));
        var event = mock(PlayerDeathEvent.class);
        when(event.getKeepInventory()).thenReturn(keep);
        when(event.getDrops()).thenReturn(drops);
        bus.fire(event);
        assertEquals(List.of(ordinary),drops);
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void directClickOpensAfterInventoryEventOnlyWhileOnline(boolean disconnect) {
        var view = mock(InventoryView.class);
        var chest = mock(Inventory.class);
        var hub = mock(HubScreen.class);
        when(view.getTopInventory()).thenReturn(chest);
        when(chest.getHolder()).thenReturn(hub);
        when(view.getPlayer()).thenReturn(player);
        when(view.getItem(54)).thenReturn(compass);
        when(hub.viewer(player)).thenReturn(true);
        var event = new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 54, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        when(player.isOnline()).thenReturn(!disconnect);
        when(player.isInsideVehicle()).thenReturn(true);
        var scheduler = mock(BukkitScheduler.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bus.fire(event);
            assertTrue(event.isCancelled());
            new HubChestFallback(core).click(event);
            verify(hub, never()).inventoryClick(anyInt(), any(), any(), any());
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(core),task.capture());
            task.getValue().run();
            verify(api.gui().hub(),times(disconnect ? 0 : 1)).open(player,null);
        }
    }
    @Test void usingTheItemInTheWorldOpensTheMainMenuNotTheHub() {
        when(player.isOnline()).thenReturn(true);
        var event = new org.bukkit.event.player.PlayerInteractEvent(player, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, compass, null,
                org.bukkit.block.BlockFace.SELF);
        var scheduler = mock(BukkitScheduler.class);
        try (var bukkit = mockStatic(Bukkit.class); var menu = mockStatic(Vystorm.vystorm_core.commands.Menu.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bus.fire(event);
            assertTrue(event.useItemInHand() == org.bukkit.event.Event.Result.DENY || event.isCancelled());
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(core),task.capture());
            task.getValue().run();
            menu.verify(() -> Vystorm.vystorm_core.commands.Menu.openHome(player));
            verify(api.gui().hub(), never()).open(any(), any());
        }
    }
}
