package Vystorm.vystorm_core.hub;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

@FunctionalInterface
public interface HubTabContent {
    void render(HubCanvas canvas, Player p);

    /** Server thread, during the inventory event. Return true to consume the click and prevent the default move. */
    default boolean inventoryClick(Player p, int rawSlot, ItemStack current, ItemStack cursor, ClickType type) {
        return false;
    }
}
