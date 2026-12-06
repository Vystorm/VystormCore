package Vystorm.vystorm_core.screen.internal;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class ChestSlotsTest {
    @Test void givenOpenChest_whenPageChanges_thenOnlyChangedAndVacatedSlotsAreWritten() {
        Inventory chest = mock(Inventory.class);
        ItemStack kept = mock(ItemStack.class), changed = mock(ItemStack.class);
        when(chest.getSize()).thenReturn(4);
        when(chest.getItem(0)).thenReturn(kept);
        when(chest.getItem(1)).thenReturn(kept);
        when(chest.getItem(2)).thenReturn(kept);
        ItemStack[] page = {kept, changed, null, null};
        ChestSlots.update(chest, slot -> page[slot]);
        verify(chest).setItem(1, changed);
        verify(chest).setItem(2, null);
        verify(chest, times(2)).setItem(anyInt(), nullable(ItemStack.class));
    }
}
