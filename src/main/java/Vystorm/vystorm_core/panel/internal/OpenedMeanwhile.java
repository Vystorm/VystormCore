package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.compat.internal.ScreenDialogs;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;

/**
 * 0.85.3: whether a plugin's action showed the player something of its own (a dialog, a screen or a chest). The panel
 * must not come back on top of it then. Server thread only. Core-internal.
 */
final class OpenedMeanwhile {
    private OpenedMeanwhile() {}

    /** Runs {@code action}; true when it opened something for {@code player}. Its exceptions reach the caller. */
    static boolean during(DialogInterface dialogs, Player player, Runnable action) {
        ScreenSession screen = screen(player);
        Inventory chest = chest(player);
        boolean dialog = false;
        if (dialogs instanceof ScreenDialogs counted) dialog = counted.opensDuring(player, action);
        else action.run();
        if (dialog) return true;
        ScreenSession now = screen(player);
        if (now != null && now != screen && now.isOpen()) return true;
        Inventory shown = chest(player);
        return shown != null && shown != chest;
    }

    private static ScreenSession screen(Player player) {
        try { return ScreenRuntime.get().session(player).orElse(null); }
        catch (RuntimeException | LinkageError noScreens) { return null; }
    }

    /** The open menu or container; null for the player's own inventory (nothing is open then). */
    private static Inventory chest(Player player) {
        try {
            Inventory top = InventoryCompat.top(player.getOpenInventory());
            // the player's own 2x2 grid with its result is the "nothing open" view; a workbench has 10 slots
            return top instanceof CraftingInventory grid && grid.getSize() <= 5 ? null : top;
        } catch (RuntimeException | LinkageError unknown) { return null; }
    }
}
