package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreensInterface;

class ContainerClickTest {
    final InventoryView view = mock(InventoryView.class);
    final Inventory top = mock(Inventory.class);
    final PlayerInventory bottom = mock(PlayerInventory.class);
    final Player player = mock(Player.class);
    final ItemStack[] menu = new ItemStack[54], storage = new ItemStack[36];
    ItemStack cursor;

    @BeforeEach void setup() {
        when(player.getInventory()).thenReturn(bottom);
        when(player.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(top);
        when(view.getPlayer()).thenReturn(player);
        when(view.getInventory(anyInt())).thenAnswer(i -> (int)i.getArgument(0) < 54 ? top : bottom);
        when(view.convertSlot(anyInt())).thenAnswer(i -> {
            int raw = i.getArgument(0);
            return raw < 54 ? raw : ContainerClick.playerSlot(raw - 54);
        });
        bind(top, menu);
        bind(bottom, storage);
        when(player.getItemOnCursor()).thenAnswer(i -> cursor);
        doAnswer(i -> { cursor = i.getArgument(0); return null; }).when(player).setItemOnCursor(any());
    }

    void bind(Inventory inventory, ItemStack[] slots) {
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getItem(anyInt())).thenAnswer(i -> slots[(int)i.getArgument(0)]);
        doAnswer(i -> { slots[(int)i.getArgument(0)] = i.getArgument(1); return null; })
                .when(inventory).setItem(anyInt(), any());
    }

    ItemStack stack(Material type, int amount) {
        ItemStack item = mock(ItemStack.class);
        int[] count = {amount};
        when(item.getType()).thenReturn(type);
        when(item.getAmount()).thenAnswer(i -> count[0]);
        when(item.getMaxStackSize()).thenReturn(64);
        doAnswer(i -> { count[0] = i.getArgument(0); return null; }).when(item).setAmount(anyInt());
        when(item.clone()).thenAnswer(i -> stack(type, count[0]));
        when(item.isSimilar(any())).thenAnswer(i -> ((ItemStack)i.getArgument(0)).getType() == type);
        return item;
    }

    void click(int raw, boolean right, Consumer<InventoryClickEvent> event) {
        assertFalse(ContainerClick.dispatch(player, view, top, raw, right, true, event, () -> true));
    }

    @Test void shiftMovesBetweenBothInventoriesAndStopsAtCapacity() {
        when(player.isSneaking()).thenReturn(true);
        menu[0] = stack(Material.STONE, 62);
        storage[9] = stack(Material.STONE, 9);
        click(54, false, e -> {
            assertEquals(InventoryAction.MOVE_TO_OTHER_INVENTORY, e.getAction());
            assertEquals(ClickType.SHIFT_LEFT, e.getClick());
            assertEquals(54, e.getRawSlot());
            assertEquals(9, e.getSlot());
            assertSame(bottom, e.getClickedInventory());
        });
        assertNull(storage[9]);
        assertEquals(64, menu[0].getAmount());
        assertEquals(7, menu[1].getAmount());
        for (int i = 0; i < 36; i++) storage[i] = stack(Material.STONE, i == 8 ? 60 : 64);
        click(1, true, e -> assertSame(top, e.getClickedInventory()));
        assertEquals(64, storage[8].getAmount());
        assertEquals(3, menu[1].getAmount());
    }

    @Test void hubQuickMoveMergesAndReturnsToPlayerStorageWithoutTouchingTheFrame() {
        storage[9] = stack(Material.STONE, 8);
        storage[0] = stack(Material.STONE, 63);
        ContainerClick.quickMovePlayer(bottom,9);
        assertNull(storage[9]);
        assertEquals(64,storage[0].getAmount());
        assertEquals(7,storage[1].getAmount());
        ContainerClick.quickMovePlayer(bottom,1);
        assertNull(storage[1]);
        assertEquals(7,storage[9].getAmount());
        assertNull(menu[0]);
    }

    @Test void hubCollectFillsCursorFromPlayerStacksWithoutTakingDisplayCopies() {
        cursor = stack(Material.STONE, 55);
        menu[0] = stack(Material.STONE, 5);
        storage[9] = stack(Material.STONE, 64);
        storage[0] = stack(Material.STONE, 5);
        ContainerClick.collectPlayer(player);
        assertEquals(64,cursor.getAmount());
        assertNull(storage[0]);
        assertEquals(60,storage[9].getAmount());
        assertEquals(5,menu[0].getAmount());
    }

    @Test void splitMergePlaceOneAndSwapUseTheRealCursor() {
        menu[2] = stack(Material.STONE, 9);
        click(2, true, e -> assertEquals(InventoryAction.PICKUP_HALF, e.getAction()));
        assertEquals(4, menu[2].getAmount());
        assertEquals(5, cursor.getAmount());
        storage[0] = stack(Material.STONE, 62);
        click(81, false, e -> {
            assertEquals(InventoryType.SlotType.QUICKBAR, e.getSlotType());
            assertEquals(InventoryAction.PLACE_SOME, e.getAction());
        });
        assertEquals(3, cursor.getAmount());
        assertEquals(64, storage[0].getAmount());
        click(54, true, e -> assertEquals(InventoryAction.PLACE_ONE, e.getAction()));
        assertEquals(1, storage[9].getAmount());
        menu[1] = stack(Material.DIAMOND, 7);
        click(1, false, e -> assertEquals(InventoryAction.SWAP_WITH_CURSOR, e.getAction()));
        assertEquals(2, menu[1].getAmount());
        assertEquals(7, cursor.getAmount());
        assertEquals(Material.DIAMOND, cursor.getType());
        click(55, false, e -> assertEquals(InventoryAction.PLACE_ALL, e.getAction()));
        assertNull(cursor);
        assertEquals(7, storage[10].getAmount());
    }

    @Test void cancelledOrChangedSlotsAndReplacedViewsAreNeverMovedAgain() {
        storage[0] = stack(Material.STONE, 8);
        when(player.isSneaking()).thenReturn(true);
        click(81, false, e -> { storage[0] = null; e.setCancelled(true); });
        assertNull(menu[0]);
        storage[0] = stack(Material.STONE, 8);
        click(81, false, e -> storage[0].setAmount(4));
        assertEquals(4, storage[0].getAmount());
        assertNull(menu[0]);
        ContainerClick.dispatch(player, view, top, 81, false, true, e -> {}, () -> false);
        assertEquals(4, storage[0].getAmount());
    }

    @Test void closeHandsTheCarriedItemsToTheNativeCloseExactlyOnce() {
        menu[0] = stack(Material.DIAMOND, 6);
        click(0, false, e -> assertEquals(InventoryAction.PICKUP_ALL, e.getAction()));
        when(player.isOnline()).thenReturn(true);
        InventoryView replacement = mock(InventoryView.class);
        doAnswer(i -> {
            assertEquals(6, cursor.getAmount());
            assertNull(menu[0]);
            when(player.getOpenInventory()).thenReturn(replacement);
            return null;
        }).when(player).closeInventory();
        InventoryScreens.closeContainer(player, top);
        InventoryScreens.closeContainer(player, top);
        verify(player, times(1)).closeInventory();
    }

    @Test void menuOnlyModeStillHandsUncancelledPickupsToTheChest() {
        menu[0] = stack(Material.STONE, 8);
        assertTrue(ContainerClick.dispatch(player, view, top, 0, false, false,
                e -> assertEquals(InventoryAction.PICKUP_ALL, e.getAction()), () -> true));
        assertEquals(8, menu[0].getAmount());
        assertNull(cursor);
        assertFalse(ContainerClick.dispatch(player, view, top, 54, false, false,
                e -> fail("bottom is not displayed"), () -> true));
    }

    @Test void givenReleasedExclusions_whenUpgrading_thenExistingValuesAndTextArePreserved() throws Exception {
        String key = "screens.inventories-exclude";
        var old = List.of("DeepInventory", "SkyInventory", "Limitless");
        var config = new YamlConfiguration();
        config.loadFromString("# Keep native chests on this server\nscreens:\n  inventories-exclude: [DeepInventory, SkyInventory, Limitless]\n");
        String before = config.saveToString();
        assertFalse(InventoryScreens.upgradeDefaults(config));
        assertEquals(old, config.getStringList(key));
        assertEquals(before, config.saveToString());
    }

    @Test void givenFailedYamlLoad_whenCheckingInventoryDefaults_thenNoSaveIsRequested() {
        // Bukkit supplies an empty configuration backed by the shipped defaults after a parse error.
        var config = new YamlConfiguration();
        config.addDefault("screens.inventories-exclude", List.of("SkyInventory", "Limitless"));
        assertFalse(InventoryScreens.upgradeDefaults(config));
        assertTrue(config.getKeys(false).isEmpty());
    }

    @Test void managerKeepsOnlyTheMarkedInventoryAsChest() {
        ScreensInterface.DEFAULT.keepAsChest(top);
        assertTrue(InventoryScreens.keptAsChest(top));
        assertFalse(InventoryScreens.keptAsChest(bottom));
    }

    @Test void combinedLayoutFitsProfileAndExposesEveryRawSlotInOrder() {
        var label = Component.text("Menu");
        for (int columns : List.of(3, 5, 9)) {
            int count = columns == 9 ? 54 : columns == 5 ? 5 : 9;
            var slots = InventoryScreenLayoutTest.chest(count + 36);
            for (ScreenProfile profile : List.of(ScreenProfile.DEFAULT, new ScreenProfile(3840.0/1009, 70, 1),
                    new ScreenProfile(1, 30, 1.6))) {
                var layout = InventoryScreenLayout.combo(label, slots.subList(0, count), columns,
                        slots.subList(count, count + 36), profile, label, label, label, label, Material.STONE).layout();
                assertTrue(layout.width() <= profile.viewWidth() * .92 + 1e-9);
                assertTrue(layout.height() <= profile.viewHeight() * .86 + 1e-9);
                int raw = 0;
                for (var widget : layout.widgets()) {
                    assertTrue(widget.u() >= -1e-9 && widget.u() + widget.width() <= layout.width() + 1e-9, widget.id());
                    assertTrue(widget.v() >= -1e-9 && widget.v() + widget.height() <= layout.height() + 1e-9, widget.id());
                    if (InventoryScreenLayout.slotOf(widget.id()) < 0) continue;
                    assertEquals(InventoryScreenLayout.slotId(raw++), widget.id());
                    assertSame(widget, layout.hit(widget.u()+widget.width()/2-layout.width()/2,
                            layout.height()/2-widget.v()-widget.height()/2).orElseThrow());
                }
                assertEquals(count + 36, raw);
            }
        }
    }
    // ---- 0.87.0 bridged menus: menu-only clicks of a plugin without Core; the screen never moves an item ----

    boolean bridgedClick(int raw, boolean right, Consumer<InventoryClickEvent> event) {
        return ContainerClick.dispatch(player, view, top, raw, right, false, true, event, () -> true, null);
    }

    @Test void givenBridgedMenu_whenOwnerCancels_thenEventReachesItAndNothingMoves() {
        menu[13] = stack(Material.DIAMOND, 5);
        List<InventoryClickEvent> seen = new java.util.ArrayList<>();
        assertFalse(bridgedClick(13, true, e -> { seen.add(e); e.setCancelled(true); }));
        assertEquals(1, seen.size());
        assertEquals(ClickType.RIGHT, seen.get(0).getClick());
        assertEquals(13, seen.get(0).getRawSlot());
        assertSame(top, seen.get(0).getClickedInventory());
        assertSame(view, seen.get(0).getView());
        assertEquals(5, menu[13].getAmount());
        assertNull(cursor);
    }

    @Test void givenBridgedMenuAndSneaking_whenOwnerCancels_thenItGetsShiftClickAndNothingMoves() {
        when(player.isSneaking()).thenReturn(true);
        menu[4] = stack(Material.EMERALD, 64);
        ClickType[] type = new ClickType[1];
        assertFalse(bridgedClick(4, false, e -> { type[0] = e.getClick(); assertEquals(InventoryAction.MOVE_TO_OTHER_INVENTORY, e.getAction()); e.setCancelled(true); }));
        assertEquals(ClickType.SHIFT_LEFT, type[0]);
        assertEquals(64, menu[4].getAmount());
        for (ItemStack stack : storage) assertNull(stack);
    }

    @Test void givenBridgedMenu_whenOwnerLeavesPickupUncancelled_thenChestHandOverAndNothingMoves() {
        menu[0] = stack(Material.DIAMOND, 5);
        assertTrue(bridgedClick(0, false, e -> { }), "storage slot: the real chest opens");
        assertEquals(5, menu[0].getAmount());
        assertNull(cursor);
        when(player.isSneaking()).thenReturn(true);
        assertTrue(bridgedClick(0, true, e -> { }));
        assertEquals(5, menu[0].getAmount());
        for (ItemStack stack : storage) assertNull(stack);
    }

    @Test void givenBridgedMenuAndItemOnCursor_whenClicked_thenCursorIsNeverPlaced() {
        cursor = stack(Material.GOLD_INGOT, 10);
        InventoryAction[] action = new InventoryAction[1];
        assertFalse(bridgedClick(7, false, e -> action[0] = e.getAction()), "an empty slot: nothing to announce");
        assertEquals(InventoryAction.NOTHING, action[0]);
        assertNull(menu[7]);
        assertEquals(10, cursor.getAmount());
    }

    @Test void givenBridgedMenu_whenPlayerInventorySlotClicked_thenNoEventAtAll() {
        storage[9] = stack(Material.DIAMOND, 3);
        assertFalse(bridgedClick(54, false, e -> fail("menu-only screens have no player slots")));
        assertFalse(bridgedClick(-1, false, e -> fail("outside")));
        assertEquals(3, storage[9].getAmount());
    }

    @Test void givenBridgedMenu_whenOwnerGivesItemWithoutCancelling_thenScreenAddsNothing() {
        menu[2] = stack(Material.APPLE, 1);
        // a sloppy shop: hands the item over itself and forgets to cancel
        assertTrue(bridgedClick(2, false, e -> storage[0] = stack(Material.APPLE, 1)));
        assertEquals(1, menu[2].getAmount(), "the screen never takes the tile");
        assertNull(cursor);
        assertNull(storage[1]);
    }

    @Test void givenBridgedMenu_whenOwnerClosesMenuInHandler_thenNoHandOver() {
        menu[2] = stack(Material.APPLE, 1);
        assertFalse(ContainerClick.dispatch(player, view, top, 2, false, false, true, e -> { }, () -> false, null),
                "the owner closed or replaced the menu: nothing to hand over");
        assertEquals(1, menu[2].getAmount());
    }
}

