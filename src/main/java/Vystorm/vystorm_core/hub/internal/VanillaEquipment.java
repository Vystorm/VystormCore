package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.hub.ClickResult;
import Vystorm.vystorm_core.hub.HubSidebar;
import Vystorm.vystorm_core.hub.SidebarSlot;
import Vystorm.vystorm_core.main;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Server-thread view of the five equipment slots absent from an open chest's player inventory. */
enum VanillaEquipment implements HubSidebar {
    INSTANCE;

    private static final List<EquipmentSlot> SLOTS = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFF_HAND);
    private static final ClickResult IGNORED = new ClickResult(false, null);

    static ItemStack placeholder(String id) {
        return new ItemStack(switch (EquipmentSlot.valueOf(id)) {
            case HEAD -> Material.LEATHER_HELMET;
            case CHEST -> Material.LEATHER_CHESTPLATE;
            case LEGS -> Material.LEATHER_LEGGINGS;
            case FEET -> Material.LEATHER_BOOTS;
            case OFF_HAND -> Material.SHIELD;
            default -> throw new IllegalArgumentException(id);
        });
    }

    public List<SidebarSlot> slots(Player player) {
        var result = new ArrayList<SidebarSlot>(SLOTS.size());
        var lang = main.getApi().lang().core();
        for (var slot : SLOTS) {
            String id = slot.name();
            var label = lang.component(player, "hub.gear." + id.toLowerCase(Locale.ROOT));
            ItemStack item = player.getInventory().getItem(slot);
            result.add(new SidebarSlot(id, label, empty(item) ? null : item, null));
        }
        return result;
    }

    public ClickResult click(Player player, String id, ItemStack cursor, ClickType type) {
        if (player.getGameMode() == GameMode.SPECTATOR || type != ClickType.LEFT && type != ClickType.RIGHT)
            return IGNORED;
        var slot = EquipmentSlot.valueOf(id);
        var inventory = player.getInventory();
        ItemStack worn = inventory.getItem(slot);
        boolean armour = slot != EquipmentSlot.OFF_HAND;
        if (HubItem.marked(cursor) || HubItem.marked(worn)) return IGNORED;
        if (armour && !empty(worn) && player.getGameMode() != GameMode.CREATIVE
                && worn.getEnchantments().keySet().stream().anyMatch(e -> e.getKey().toString().equals("minecraft:binding_curse")))
            return IGNORED;
        if (empty(cursor)) {
            if (empty(worn)) return IGNORED;
            int count = type == ClickType.RIGHT ? (worn.getAmount() + 1) / 2 : worn.getAmount();
            inventory.setItem(slot, portion(worn, worn.getAmount() - count));
            return new ClickResult(true, portion(worn, count));
        }
        if (armour && cursor.getType().getEquipmentSlot() != slot) return IGNORED;
        int limit = armour ? 1 : cursor.getMaxStackSize();
        if (!empty(worn) && !cursor.isSimilar(worn)) {
            if (cursor.getAmount() > limit) return IGNORED;
            inventory.setItem(slot, cursor.clone());
            return new ClickResult(true, worn.clone());
        }
        int before = empty(worn) ? 0 : worn.getAmount();
        int count = Math.min(limit - before, type == ClickType.RIGHT ? 1 : cursor.getAmount());
        if (count <= 0) return IGNORED;
        inventory.setItem(slot, portion(cursor, before + count));
        return new ClickResult(true, portion(cursor, cursor.getAmount() - count));
    }

    static boolean equipFrom(Player player, int index) {
        var inventory = player.getInventory();
        var item = inventory.getItem(index);
        if (empty(item) || HubItem.marked(item)) return false;
        var slot = item.getType().getEquipmentSlot();
        if (!SLOTS.contains(slot) || !empty(inventory.getItem(slot))) return false;
        var result = INSTANCE.click(player,slot.name(),item,ClickType.LEFT);
        if (result.handled()) inventory.setItem(index,result.newCursor());
        return result.handled();
    }

    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getAmount() <= 0 || stack.getType().isAir();
    }

    private static ItemStack portion(ItemStack stack, int count) {
        if (count == 0) return null;
        ItemStack result = stack.clone();
        result.setAmount(count);
        return result;
    }
}
