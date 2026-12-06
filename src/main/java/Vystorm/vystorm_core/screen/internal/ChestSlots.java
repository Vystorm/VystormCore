package Vystorm.vystorm_core.screen.internal;

import java.util.Objects;
import java.util.function.IntFunction;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Applies a rendered chest page to the existing inventory on the server thread. */
public final class ChestSlots {
    private ChestSlots() {}

    public static void update(Inventory inventory, IntFunction<ItemStack> contents) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack desired = contents.apply(slot);
            if (!Objects.equals(inventory.getItem(slot), desired)) inventory.setItem(slot, desired);
        }
    }
}
