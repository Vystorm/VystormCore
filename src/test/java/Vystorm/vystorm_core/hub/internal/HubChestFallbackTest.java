package Vystorm.vystorm_core.hub.internal;

import java.util.Set;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class HubChestFallbackTest {
    final Plugin core = mock(Plugin.class, RETURNS_DEEP_STUBS);
    final HubChestFallback fallback = new HubChestFallback(core);
    final HubScreen hub = mock(HubScreen.class);
    final Inventory chest = mock(Inventory.class);
    final Player p = mock(Player.class);
    HubChestFallbackTest() {
        when(chest.getHolder()).thenReturn(hub);
        when(chest.getSize()).thenReturn(54);
        when(hub.viewer(p)).thenReturn(true);
    }

    @Test void compactChestLeavesAllNativeInventorySlotsInteractive() {
        when(chest.getSize()).thenReturn(27);
        var drag = mock(InventoryDragEvent.class);
        when(drag.getInventory()).thenReturn(chest);
        when(drag.getRawSlots()).thenReturn(Set.of(27,62));
        fallback.drag(drag);
        verify(drag, never()).setCancelled(true);
        var event = mock(InventoryClickEvent.class);
        when(event.getInventory()).thenReturn(chest);
        when(event.getWhoClicked()).thenReturn(p);
        when(event.getRawSlot()).thenReturn(27);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        fallback.click(event);
        verify(hub).inventoryClick(27,null,null,ClickType.LEFT);
        verify(event, never()).setCancelled(true);
    }

    @Test void disconnectWithHubOpenDiscardsPendingClick() {
        var event = mock(InventoryClickEvent.class);
        var cell = new HubScreen.Cell(Component.text("Ring"),null,type -> {});
        when(event.getInventory()).thenReturn(chest);
        when(event.getWhoClicked()).thenReturn(p);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.isLeftClick()).thenReturn(true);
        when(hub.cell(0)).thenReturn(cell);
        var scheduler = core.getServer().getScheduler();
        fallback.click(event);
        verify(event).setCancelled(true);
        var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTask(eq(core),task.capture());
        when(hub.live()).thenReturn(false);
        task.getValue().run();
        verify(hub,never()).click(any(),any());
        verify(p,never()).setItemOnCursor(any());
    }

    @Test void dragFromPlayerNeverReplacesDisplayCopies() {
        var event = mock(InventoryDragEvent.class);
        when(event.getInventory()).thenReturn(chest);
        when(event.getRawSlots()).thenReturn(Set.of(0,55));
        fallback.drag(event);
        verify(event).setCancelled(true);
    }

    @Test void collectFromPlayerNeverCollectsDisplayCopies() {
        var event = mock(InventoryClickEvent.class);
        when(event.getInventory()).thenReturn(chest);
        when(event.getRawSlot()).thenReturn(54);
        when(event.getAction()).thenReturn(InventoryAction.COLLECT_TO_CURSOR);
        fallback.click(event);
        verify(event).setCancelled(true);
    }
}
