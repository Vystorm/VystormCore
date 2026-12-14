package Vystorm.vystorm_core.screen.internal;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Ordinary container and player storage slots. The only carried stack is Bukkit's real cursor. */
public final class ContainerClick {
    private ContainerClick() {}

    /** Returns true when the legacy menu-only screen should hand over to the chest. */
    static boolean dispatch(Player player, InventoryView view, Inventory top, int raw, boolean right, boolean combo,
                            Consumer<InventoryClickEvent> dispatch, BooleanSupplier stillOpen) {
        return dispatch(player, view, top, raw, right, combo, dispatch, stillOpen, null);
    }

    static boolean dispatch(Player player, InventoryView view, Inventory top, int raw, boolean right, boolean combo,
                            Consumer<InventoryClickEvent> dispatch, BooleanSupplier stillOpen, Runnable shiftDeposit) {
        return dispatch(player, view, top, raw, right, combo, false, dispatch, stillOpen, shiftDeposit);
    }

    /**
     * {@code menuShift} (0.87.0, bridged menus): a sneaking player sends shift-clicks on menu-only screens too. Like
     * every click of a menu-only screen it is only announced: when the owner leaves an item-moving click uncancelled,
     * nothing moves and the result is true (hand over to the real chest).
     */
    static boolean dispatch(Player player, InventoryView view, Inventory top, int raw, boolean right, boolean combo, boolean menuShift,
                            Consumer<InventoryClickEvent> dispatch, BooleanSupplier stillOpen, Runnable shiftDeposit) {
        int offset = raw - top.getSize();
        boolean fromTop = offset < 0;
        if (raw < 0 || !fromTop && (!combo || offset >= 36)) return false;
        Inventory inventory = fromTop ? top : player.getInventory();
        int slot = fromTop ? raw : playerSlot(offset);
        boolean shift = (combo || menuShift) && player.isSneaking();
        ItemStack before = snapshot(inventory.getItem(slot));
        ItemStack cursor = snapshot(player.getItemOnCursor());
        Move move = plan(inventory, before, combo ? cursor : null, right, shift);
        ClickType type = right ? ClickType.RIGHT : ClickType.LEFT;
        if (shift) type = right ? ClickType.SHIFT_RIGHT : ClickType.SHIFT_LEFT;
        InventoryType.SlotType slotType = !fromTop && slot < 9 ? InventoryType.SlotType.QUICKBAR : InventoryType.SlotType.CONTAINER;
        InventoryClickEvent event = new InventoryClickEvent(view, slotType, raw, type, move.action());
        dispatch.accept(event);
        if (!event.isCancelled() && move.action() != InventoryAction.NOTHING && stillOpen.getAsBoolean()) {
            if (!combo) return true;
            // A listener can edit the clicked stack or the real cursor even without cancelling.
            if (same(before, inventory.getItem(slot))
                    && same(cursor, player.getItemOnCursor())) {
                if (shift && !fromTop && shiftDeposit != null) shiftDeposit.run();
                else apply(move, player, inventory, slot, fromTop ? player.getInventory() : top, fromTop);
            }
        }
        return false;
    }

    private static boolean same(ItemStack before, ItemStack now) {
        if (before == null) return empty(now);
        return !empty(now) && before.getAmount() == now.getAmount() && before.isSimilar(now);
    }

    private static ItemStack snapshot(ItemStack stack) {
        return empty(stack) ? null : stack.clone();
    }

    static int playerSlot(int offset) {
        return (offset + 9) % 36;
    }

    static boolean empty(ItemStack stack) {
        return stack == null || stack.getAmount() <= 0 || stack.getType() == Material.AIR;
    }

    static ItemStack copy(ItemStack stack, int amount) {
        if (amount <= 0) return null;
        ItemStack result = stack.clone();
        result.setAmount(amount);
        return result;
    }

    private static boolean accepts(Inventory target, ItemStack stack) {
        return !stack.getType().name().endsWith("SHULKER_BOX") || target.getType() != InventoryType.SHULKER_BOX;
    }

    record Move(InventoryAction action, int count) {}

    static Move plan(Inventory inventory, ItemStack slot, ItemStack cursor, boolean right, boolean shift) {
        if (shift) return new Move(empty(slot) ? InventoryAction.NOTHING : InventoryAction.MOVE_TO_OTHER_INVENTORY, 0);
        if (empty(cursor)) {
            if (empty(slot)) return new Move(InventoryAction.NOTHING, 0);
            return new Move(right ? InventoryAction.PICKUP_HALF : InventoryAction.PICKUP_ALL,
                    right ? (slot.getAmount() + 1) / 2 : slot.getAmount());
        }
        int limit = Math.min(cursor.getMaxStackSize(), inventory.getMaxStackSize());
        if (!accepts(inventory, cursor)) return new Move(InventoryAction.NOTHING, 0);
        if (!empty(slot) && !cursor.isSimilar(slot))
            return new Move(cursor.getAmount() <= limit ? InventoryAction.SWAP_WITH_CURSOR : InventoryAction.NOTHING, 0);
        int room = limit - (empty(slot) ? 0 : slot.getAmount());
        int count = Math.min(room, right ? 1 : cursor.getAmount());
        if (count <= 0) return new Move(InventoryAction.NOTHING, 0);
        return new Move(right || !empty(slot) && count == 1 ? InventoryAction.PLACE_ONE :
                count == cursor.getAmount() ? InventoryAction.PLACE_ALL : InventoryAction.PLACE_SOME, count);
    }

    static void apply(Move move, Player player, Inventory inventory, int index, Inventory other, boolean fromTop) {
        ItemStack slot = inventory.getItem(index);
        ItemStack cursor = player.getItemOnCursor();
        switch (move.action()) {
            case PICKUP_ALL, PICKUP_HALF -> {
                inventory.setItem(index, copy(slot, slot.getAmount() - move.count()));
                player.setItemOnCursor(copy(slot, move.count()));
            }
            case PLACE_ALL, PLACE_SOME, PLACE_ONE -> {
                inventory.setItem(index, copy(cursor, (empty(slot) ? 0 : slot.getAmount()) + move.count()));
                player.setItemOnCursor(copy(cursor, cursor.getAmount() - move.count()));
            }
            case SWAP_WITH_CURSOR -> {
                inventory.setItem(index, cursor.clone());
                player.setItemOnCursor(slot.clone());
            }
            case MOVE_TO_OTHER_INVENTORY -> transfer(inventory, index, other, fromTop);
            default -> { }
        }
    }

    private static void transfer(Inventory source, int index, Inventory target, boolean toPlayer) {
        ItemStack stack = source.getItem(index);
        if (!accepts(target, stack)) return;
        transfer(source,index,target,toPlayer ? 36 : target.getSize(),i -> toPlayer ? playerSlot(35-i) : i);
    }

    /** In the hub the destination of a quick move is the other part of the player's storage. */
    public static void quickMovePlayer(org.bukkit.inventory.PlayerInventory inventory, int index) {
        if (index < 0 || index >= 36 || empty(inventory.getItem(index))) return;
        int first = index < 9 ? 9 : 0;
        transfer(inventory,index,inventory,index < 9 ? 27 : 9,i -> first+i);
    }

    /** Double-click in the hub collects only real player stacks, leaving the sidebar display copies alone. */
    public static void collectPlayer(Player player) {
        var cursor = player.getItemOnCursor();
        if (empty(cursor)) return;
        var inventory = player.getInventory();
        int count = cursor.getAmount(), limit = cursor.getMaxStackSize();
        for (boolean fullStacks : new boolean[]{false,true}) {
            for (int i=0; i<36 && count<limit; i++) {
                int slot = playerSlot(i);
                var stack = inventory.getItem(slot);
                if (empty(stack) || (stack.getAmount() >= limit) != fullStacks || !cursor.isSimilar(stack)) continue;
                int moved = Math.min(limit-count,stack.getAmount());
                inventory.setItem(slot,copy(stack,stack.getAmount()-moved));
                count += moved;
            }
        }
        if (count != cursor.getAmount()) player.setItemOnCursor(copy(cursor,count));
    }

    private static void transfer(Inventory source, int index, Inventory target, int slots,
                                 java.util.function.IntUnaryOperator destination) {
        ItemStack stack = source.getItem(index);
        int remaining = stack.getAmount();
        int limit = Math.min(stack.getMaxStackSize(), target.getMaxStackSize());
        // Vanilla fills matching stacks before empty cells, in reverse view order when withdrawing.
        for (boolean fillEmpty : new boolean[]{false, true}) {
            for (int i = 0; i < slots && remaining > 0; i++) {
                int dest = destination.applyAsInt(i);
                ItemStack existing = target.getItem(dest);
                if (empty(existing) != fillEmpty || (!fillEmpty && !stack.isSimilar(existing))) continue;
                int before = fillEmpty ? 0 : existing.getAmount();
                int moved = Math.min(remaining, limit - before);
                if (moved <= 0) continue;
                target.setItem(dest, copy(stack, before + moved));
                remaining -= moved;
            }
        }
        if (remaining != stack.getAmount()) source.setItem(index, copy(stack, remaining));
    }
}
