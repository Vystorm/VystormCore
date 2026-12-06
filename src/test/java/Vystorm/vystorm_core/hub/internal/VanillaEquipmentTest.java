package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.hub.HubSidebar;
import Vystorm.vystorm_core.hub.SidebarSlot;
import Vystorm.vystorm_core.main;
import java.util.List;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VanillaEquipmentTest {
    final Player player = mock(Player.class, RETURNS_DEEP_STUBS);
    final VanillaEquipment gear = VanillaEquipment.INSTANCE;

    ItemStack stack(Material material, int amount) {
        var item = mock(ItemStack.class);
        int[] count = {amount};
        when(item.getType()).thenReturn(material);
        when(item.getAmount()).thenAnswer(call -> count[0]);
        doAnswer(call -> { count[0] = call.getArgument(0); return null; }).when(item).setAmount(anyInt());
        when(item.clone()).thenAnswer(call -> stack(material, count[0]));
        when(item.getMaxStackSize()).thenReturn(64);
        return item;
    }

    @Test void splitOffhandAndEquipOneFromCursorUseRealSlots() {
        var material = mock(Material.class);
        var items = stack(material, 7);
        when(player.getInventory().getItem(EquipmentSlot.OFF_HAND)).thenReturn(items);
        var result = gear.click(player,"OFF_HAND",null,ClickType.RIGHT);
        assertEquals(4,result.newCursor().getAmount());
        verify(player.getInventory()).setItem(eq(EquipmentSlot.OFF_HAND),argThat(s -> s.getAmount()==3));
        when(material.getEquipmentSlot()).thenReturn(EquipmentSlot.HEAD);
        when(player.getInventory().getItem(EquipmentSlot.HEAD)).thenReturn(null);
        assertEquals(6,gear.click(player,"HEAD",items,ClickType.LEFT).newCursor().getAmount());
        verify(player.getInventory()).setItem(eq(EquipmentSlot.HEAD),argThat(s -> s.getAmount()==1));
        assertFalse(gear.click(player,"FEET",items,ClickType.LEFT).handled());
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        assertFalse(gear.click(player,"OFF_HAND",null,ClickType.LEFT).handled());
    }

    @Test void emptyProviderFallsBackAndStaleVanillaSlotCannotChangeEquipment() {
        var registry = new HubRegistry();
        var plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        var provider = mock(HubSidebar.class);
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        try (var core = mockStatic(main.class)) {
            core.when(main::getApi).thenReturn(api);
            registry.sidebar(plugin,provider);
            var fallback = SidebarView.forHub(registry,player);
            assertEquals(List.of("HEAD","CHEST","LEGS","FEET","OFF_HAND"),
                    fallback.slots().stream().map(SidebarSlot::id).toList());
            when(provider.slots(player)).thenReturn(List.of(new SidebarSlot("ring",null,null,null)));
            assertSame(provider, SidebarView.forHub(registry,player).provider());
            fallback.click(registry,player,0,ClickType.LEFT);
            verify(player,never()).setItemOnCursor(any());
            registry.removeAll(plugin);
            assertSame(gear, SidebarView.forHub(registry,player).provider());
        }
    }

    @Test void shiftEquippingOnlyConsumesOneFromTheSource() {
        var material = mock(Material.class);
        when(material.getEquipmentSlot()).thenReturn(EquipmentSlot.HEAD);
        var items = stack(material,3);
        var inventory = player.getInventory();
        when(inventory.getItem(10)).thenReturn(items);
        when(inventory.getItem(EquipmentSlot.HEAD)).thenReturn(null);
        assertTrue(VanillaEquipment.equipFrom(player,10));
        verify(inventory).setItem(eq(10),argThat(s -> s.getAmount()==2));
        verify(inventory).setItem(eq(EquipmentSlot.HEAD),argThat(s -> s.getAmount()==1));
    }
}
