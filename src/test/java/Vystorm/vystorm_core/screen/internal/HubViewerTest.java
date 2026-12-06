package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.hub.*;
import Vystorm.vystorm_core.hub.internal.HubChestFallback;
import Vystorm.vystorm_core.hub.internal.HubScreen;
import Vystorm.vystorm_core.main;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubViewerTest {
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void givenTwoTabsWhenViewerClicksAndRefreshesThenOnlySelectedTabReceivesInput(boolean screen) {
        var owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("Example");
        var viewer = mock(Player.class, RETURNS_DEEP_STUBS);
        var otherViewer = mock(Player.class, RETURNS_DEEP_STUBS);
        when(viewer.isOnline()).thenReturn(true);
        when(otherViewer.isOnline()).thenReturn(true);
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        var first = mock(HubTabContent.class);
        var second = mock(HubTabContent.class);
        var manager = HubInterface.DEFAULT;
        var chest = mock(Inventory.class);
        var otherChest = mock(Inventory.class);
        var current = mock(ItemStack.class);
        var cursor = mock(ItemStack.class);
        when(viewer.getItemOnCursor()).thenReturn(cursor);
        when(viewer.getOpenInventory().getTopInventory()).thenReturn(chest);
        when(otherViewer.getOpenInventory().getTopInventory()).thenReturn(otherChest);
        var displayMaterial = mock(org.bukkit.Material.class);
        try (var core = mockStatic(main.class); var platform = mockStatic(PlatformCompat.class);
             var paper = mockConstruction(ItemStack.class, (stack, context) -> {
                 when(stack.getType()).thenReturn(displayMaterial);
                 when(stack.clone()).thenReturn(stack);
             })) {
            core.when(main::getApi).thenReturn(api);
            Inventory[] chests = {chest, otherChest};
            int[] opened = {0};
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), eq(54), nullable(Component.class)))
                    .thenAnswer(call -> {
                        Inventory next = chests[opened[0]++];
                        when(next.getHolder()).thenReturn(call.getArgument(0));
                        return next;
                    });
            String other = manager.tab(owner, new HubTab("first", Component.text("First"), 0, p -> true, first));
            var tab = HubTab.localized("storage", p -> Component.text(p == viewer ? "Lager" : "Storage"), 1, p -> true, second);
            String selected = manager.tab(owner, tab);
            manager.open(viewer, selected);
            manager.open(otherViewer, selected);
            var hub = (HubScreen) chest.getHolder();
            var otherHub = (HubScreen) otherChest.getHolder();
            int otherRevision = otherHub.revision();
            assertEquals(Component.text("Storage"), otherHub.selectedLabel());
            hub.screen(screen);
            assertEquals(Component.text("Lager"), hub.selectedLabel());
            assertEquals(hub.selectedLabel(), hub.cell(HubChestFallback.tabSlot(1)).label());
            var view = viewer.getOpenInventory();
            when(view.getPlayer()).thenReturn(viewer);
            when(view.getCursor()).thenReturn(cursor);
            when(view.getItem(62)).thenReturn(current);
            when(chest.getSize()).thenReturn(54);
            when(viewer.isSneaking()).thenReturn(true);
            when(viewer.getInventory().getItem(17)).thenReturn(current);
            when(current.getAmount()).thenReturn(8);
            when(current.clone()).thenReturn(current);
            when(second.inventoryClick(viewer, 62, current, cursor, ClickType.SHIFT_LEFT)).thenReturn(true);
            var listener = new HubChestFallback(owner);
            if (screen) {
                ContainerClick.dispatch(viewer, view, chest, 62, false, true, event -> {
                    listener.click(event);
                    assertTrue(event.isCancelled());
                }, () -> true);
            } else {
                var event = new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 62,
                        ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);
                listener.click(event);
                assertTrue(event.isCancelled());
            }
            verify(second).inventoryClick(viewer, 62, current, cursor, ClickType.SHIFT_LEFT);
            int before = hub.revision();
            manager.refresh(viewer, other);
            manager.refresh(viewer, null);
            assertEquals(before, hub.revision());
            manager.refresh(viewer, selected);
            manager.refresh(viewer);
            assertEquals(before + 2, hub.revision());
            assertEquals(otherRevision, otherHub.revision());
            assertEquals(Component.text("Lager"), hub.selectedLabel());
            verifyNoInteractions(first);
            verify(viewer).openInventory(chest);
            verify(viewer, never()).closeInventory();
            verify(viewer, never()).setItemOnCursor(any());
            assertSame(cursor, viewer.getItemOnCursor());
            var event = new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 62,
                    ClickType.LEFT, InventoryAction.PICKUP_ALL);
            listener.click(event);
            verify(second).inventoryClick(viewer, 62, current, cursor, ClickType.LEFT);
            assertFalse(event.isCancelled());
        } finally {
            manager.removeAll(owner);
        }
    }
}
