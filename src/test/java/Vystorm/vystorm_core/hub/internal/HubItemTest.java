package Vystorm.vystorm_core.hub.internal;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubItemTest {
    final ItemStack hub = mock(ItemStack.class);
    final ItemStack real = mock(ItemStack.class);
    final ItemStack[] slots = new ItemStack[41];
    final PlayerInventory inventory = mock(PlayerInventory.class);
    HubItemTest() {
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getItem(anyInt())).thenAnswer(i -> slots[(int)i.getArgument(0)]);
        doAnswer(i -> { slots[(int)i.getArgument(0)] = i.getArgument(1); return null; })
                .when(inventory).setItem(anyInt(), nullable(ItemStack.class));
        when(hub.getAmount()).thenReturn(1);
    }
    ItemStack reconcile(int target) {
        return HubItem.reconcile(inventory, target, s -> s == hub, () -> hub);
    }
    @Test void occupiedSlotMovesRealItem() {
        slots[8] = real;
        assertNull(reconcile(8));
        assertSame(real, slots[0]);
        assertSame(hub, slots[8]);
    }
    @Test void fullInventoryReturnsExactOverflow() {
        java.util.Arrays.fill(slots, real);
        assertSame(real, reconcile(8));
    }
    @Test void removesClonesIncludingOffhand() {
        slots[0] = slots[40] = hub;
        reconcile(8);
        assertNull(slots[0]);
        assertNull(slots[40]);
        assertSame(hub, slots[8]);
    }
    @Test void spectatorHasNoItem() {
        slots[8] = hub;
        reconcile(-1);
        assertNull(slots[8]);
    }
    @ParameterizedTest @EnumSource(value=ClickType.class, names={"SHIFT_LEFT","NUMBER_KEY","SWAP_OFFHAND","DOUBLE_CLICK","MIDDLE","DROP","CONTROL_DROP"})
    void guardedClicksCannotTransfer(ClickType click) {
        assertTrue(HubItemListener.blockClick(click, true, false, false));
    }
    @Test void numberKeyIntoOtherInventoryIsBlocked() {
        assertTrue(HubItemListener.blockClick(ClickType.NUMBER_KEY, false, false, true));
    }
}
