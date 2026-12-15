package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.compat.InventoryCompat;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.plugin.Plugin;

/** Only Core's own backing inventory. Vanilla manages the player's cursor on close. */
public final class HubChestFallback implements Listener {
    private final Plugin core;
    public HubChestFallback(Plugin core) { this.core = core; }
    public static int sidebarSlot(int n) { return n / 2 * 9 + n % 2; }
    public static int tabSlot(int x) { return 2 + x; }
    public static int bodySlot(int x, int y) { return (y + 1) * 9 + 2 + x; }

    @EventHandler public void click(InventoryClickEvent e) {
        if (!(InventoryCompat.menuHolder(e.getInventory()) instanceof HubScreen hub)) return;
        if (e.getRawSlot() >= e.getInventory().getSize()) {
            boolean handled = !e.isCancelled() && hub.viewer(e.getWhoClicked())
                    && hub.inventoryClick(e.getRawSlot(), e.getCurrentItem(), e.getCursor(), e.getClick());
            if (handled || e.isShiftClick() || e.getAction() == InventoryAction.COLLECT_TO_CURSOR) e.setCancelled(true);
            return;
        }
        if (e.getRawSlot() < 0) return;
        boolean allowed = hub.viewer(e.getWhoClicked()) && (!e.isCancelled() || e.getWhoClicked().getGameMode() == org.bukkit.GameMode.SPECTATOR);
        e.setCancelled(true);
        if (!allowed || !(e.isLeftClick() || e.isRightClick()) || e.getClick() == ClickType.DOUBLE_CLICK) return;
        int raw = e.getRawSlot();
        var action = hub.cell(raw);
        if (action == null || action.click() == null) return;
        var type = e.getClick();
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "hub").entity(e.getWhoClicked(), () -> {
            if (hub.live() && hub.cell(raw) == action) hub.click(action, type);
        });
    }

    @EventHandler public void drag(InventoryDragEvent e) {
        if (InventoryCompat.menuHolder(e.getInventory()) instanceof HubScreen
                && e.getRawSlots().stream().anyMatch(i -> i < e.getInventory().getSize()))
            e.setCancelled(true);
    }

    public static void poll(Player p) {
        if (InventoryCompat.menuHolder(InventoryCompat.top(p.getOpenInventory())) instanceof HubScreen hub && hub.live()) hub.poll();
    }
}
