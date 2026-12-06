package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.PlatformCompat;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

public final class HubItem {
    static final NamespacedKey MARK = NamespacedKey.fromString("vystorm_core:hub_item");
    private final Plugin core;
    private final API api;

    HubItem(Plugin core, API api) {
        this.core = core;
        this.api = api;
    }

    public static boolean marked(ItemStack stack) {
        return stack != null && stack.getType() == Material.COMPASS && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer().has(MARK, PersistentDataType.BYTE);
    }

    private ItemStack create(Player p) {
        ItemStack stack = new ItemStack(Material.COMPASS);
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(MARK, PersistentDataType.BYTE, (byte) 1);
        PlatformCompat.displayName(meta, api.lang().core().component(p, "hub.title"));
        try {
            ItemMeta.class.getMethod("setItemModel", NamespacedKey.class).invoke(meta, NamespacedKey.fromString("vystorm_core:hub"));
        } catch (ReflectiveOperationException legacy) { /* Legacy clients show a named compass. */ }
        stack.setItemMeta(meta);
        return stack;
    }

    int slot(Player p) {
        return Math.clamp((int)api.settings().prefs().number(core, p, "hub-slot",
                core.getConfig().getInt("hub.item.slot", 8)), 0, 8);
    }

    void sync(Player p) {
        if (!p.isOnline() || p.isDead()) return;
        boolean enabled = p.getGameMode() != GameMode.SPECTATOR && core.getConfig().getBoolean("hub.item.enabled", true)
                && api.settings().prefs().bool(core, p, "hub-item", true)
                && !HubItemSuppression.get().suppressed(p);
        if (marked(p.getItemOnCursor())) p.setItemOnCursor(null);
        ItemStack overflow = reconcile(p.getInventory(), enabled ? slot(p) : -1, HubItem::marked, () -> create(p));
        if (overflow != null) {
            p.getWorld().dropItemNaturally(p.getLocation(), overflow);
            api.lang().core().send(p, "hub.overflow");
        }
    }

    /** Removes marked copies first so the displaced stack can occupy a freed storage cell. */
    static ItemStack reconcile(PlayerInventory inventory, int target, Predicate<ItemStack> marked, Supplier<ItemStack> create) {
        for (int i = 0; i < inventory.getSize(); i++) {
            if (i != target && marked.test(inventory.getItem(i))) inventory.setItem(i, null);
        }
        if (target < 0) return null;
        ItemStack old = inventory.getItem(target);
        if (marked.test(old) && old.getAmount() == 1) return null;
        inventory.setItem(target, create.get());
        if (old == null || marked.test(old) || old.getType() == Material.AIR) return null;
        for (int i = 0; i < 36; i++) {
            ItemStack candidate = inventory.getItem(i);
            if (candidate == null || candidate.getType() == Material.AIR) {
                inventory.setItem(i, old);
                return null;
            }
        }
        return old;
    }
}
