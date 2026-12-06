package Vystorm.vystorm_core.hub;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** Equipment shown row by row to one viewer. Core calls both methods on the server thread. */
public interface HubSidebar {
    List<SidebarSlot> slots(Player p);
    /**
     * Validate the live equipment slot, apply the equipment change once and return the resulting cursor.
     * Core owns the Bukkit cursor and applies a handled result before another input. Defer navigation
     * until after this call returns so closing a container cannot settle the cursor during the exchange.
     */
    ClickResult click(Player p, String slotId, ItemStack cursor, ClickType type);
}
