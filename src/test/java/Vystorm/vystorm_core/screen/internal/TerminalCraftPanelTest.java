package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.TerminalCrafting.Operation;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TerminalCraftPanelTest {
    @Test void givenWorkbenchLostWhileFolded_whenPolled_thenReclaimOnlyHiddenCells() {
        var provider = mock(Vystorm.vystorm_core.screen.TerminalCrafting.class);
        try (var f = new TerminalSessionTest.Fixture(provider)) {
            when(provider.width(f.p)).thenReturn(3);
            f.session.refresh();
            var hidden = mock(ItemStack.class);
            when(hidden.getAmount()).thenReturn(1);
            when(f.grid.getItem(8)).thenReturn(hidden);
            doAnswer(i -> { when(f.grid.getItem(8)).thenReturn(null); return null; }).when(f.grid).setItem(8,null);
            when(provider.width(f.p)).thenReturn(2);
            f.session.poll();
            verify(f.bottom).addItem(hidden);
            verify(f.grid,never()).setItem(eq(4),any());
            assertEquals(2,f.session.craft.width);
        }
    }

    @Test void givenRecipeList_whenScrolledAndClicked_thenRankAllMatchesAndRouteCurrentKey() {
        var provider = mock(Vystorm.vystorm_core.screen.TerminalCrafting.class);
        try (var f = new TerminalSessionTest.Fixture(provider)) {
            var recipes = java.util.stream.IntStream.range(0,8).mapToObj(n ->
                    new Vystorm.vystorm_core.screen.TerminalCrafting.Recipe("r"+n,f.icon,net.kyori.adventure.text.Component.text(n),"ore")).toList();
            when(provider.recipes(f.p)).thenReturn(recipes);
            when(provider.count(f.p,f.grid,"r7")).thenReturn(1L);
            f.session.craft.toggle();
            for (var recipe : recipes) verify(provider).count(f.p,f.grid,recipe.key());
            f.hover("recipe-0");
            f.wheel(2);
            assertEquals(2,f.session.nav.recipeOffset);
            assertEquals(0,f.session.nav.offset);
            f.click("recipe-0");
            verify(provider).act(eq(f.p),same(f.grid),eq("r1"),eq(Operation.FILL),any());
        }
    }

    @Test void givenPerPlayerFoldPreference_whenReopened_thenRestoreOnlyThatPlayer() {
        var provider = mock(Vystorm.vystorm_core.screen.TerminalCrafting.class);
        try (var f = new TerminalSessionTest.Fixture(provider)) {
            var key = org.bukkit.NamespacedKey.fromString("vystorm_core:terminal_crafting_expanded");
            var type = org.bukkit.persistence.PersistentDataType.BYTE;
            var pdc = f.p.getPersistentDataContainer();
            doAnswer(i -> {
                byte stored = i.getArgument(2);
                when(pdc.getOrDefault(key,type,(byte)0)).thenReturn(stored);
                return null;
            }).when(pdc).set(eq(key),eq(type),anyByte());
            assertFalse(f.session.craft.expanded);
            f.session.craft.toggle();
            assertTrue(new TerminalCraftPanel(f.session,provider).expanded);
        }
        try (var other = new TerminalSessionTest.Fixture(provider)) {
            assertFalse(other.session.craft.expanded);
        }
    }

    @Test void givenWorkbenchWidth_whenProjecting_thenUsePhysicalStride() {
        assertEquals(List.of(0,1,3,4),TerminalCraftPanel.cells(2));
        assertEquals(9,TerminalCraftPanel.cells(3).size());
    }

    @Test void givenCraftGestures_whenSelecting_thenUseProviderOperation() {
        assertEquals(Operation.FILL,TerminalCraftPanel.operation(false,false,false));
        assertEquals(Operation.CRAFT_MAX,TerminalCraftPanel.operation(false,true,false));
        assertEquals(Operation.GOAL,TerminalCraftPanel.operation(false,true,true));
        assertEquals(Operation.RESULT_ONCE,TerminalCraftPanel.operation(true,false,true));
        assertEquals(Operation.RESULT_MAX,TerminalCraftPanel.operation(true,true,true));
    }

    @Test void givenPhysicalGrid_whenDrainedTwice_thenReturnOnce() {
        Player player = mock(Player.class);
        Inventory grid = mock(Inventory.class);
        ItemStack stack = mock(ItemStack.class);
        when(stack.getAmount()).thenReturn(7);
        when(grid.getItem(8)).thenReturn(stack);
        doAnswer(i -> { when(grid.getItem(8)).thenReturn(null); return null; }).when(grid).setItem(8,null);
        var inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        var world = mock(org.bukkit.World.class);
        when(player.getWorld()).thenReturn(world);
        when(inv.addItem(stack)).thenReturn(new HashMap<>(Map.of(0,stack)));
        when(stack.getType()).thenReturn(org.bukkit.Material.STONE);
        var pdc = mock(org.bukkit.persistence.PersistentDataContainer.class);
        when(player.getPersistentDataContainer()).thenReturn(pdc);
        byte[] bytes = {1, 2, 3};
        try (var codec = mockStatic(Vystorm.vystorm_core.compat.StorageCompat.class);
             var loc = mockStatic(Vystorm.vystorm_core.lang.Localization.class)) {
            var language = mock(Vystorm.vystorm_core.lang.Localization.class, RETURNS_DEEP_STUBS);
            loc.when(Vystorm.vystorm_core.lang.Localization::get).thenReturn(language);
            codec.when(() -> Vystorm.vystorm_core.compat.StorageCompat.serializeAsBytes(stack)).thenReturn(bytes);
            codec.when(() -> Vystorm.vystorm_core.compat.StorageCompat.deserializeBytes(bytes)).thenReturn(stack);
            TerminalCraftPanel.settle(player,grid);
            TerminalCraftPanel.settle(player,grid);
            verify(inv).addItem(stack);
            var key = org.mockito.ArgumentCaptor.forClass(org.bukkit.NamespacedKey.class);
            verify(pdc).set(key.capture(), eq(org.bukkit.persistence.PersistentDataType.BYTE_ARRAY), eq(bytes));
            when(pdc.getKeys()).thenReturn(java.util.Set.of(key.getValue()));
            when(pdc.get(key.getValue(), org.bukkit.persistence.PersistentDataType.BYTE_ARRAY)).thenReturn(bytes);
            when(inv.addItem(stack)).thenReturn(new HashMap<>());
            TerminalCraftPanel.collect(player);
            verify(pdc).remove(key.getValue());
        }
        verify(world, never()).dropItemNaturally(any(),any());
        verify(player,never()).setItemOnCursor(any());
    }
}
