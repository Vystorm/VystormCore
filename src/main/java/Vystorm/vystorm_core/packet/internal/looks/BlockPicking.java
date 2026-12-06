package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Server-thread registry and inventory transaction shared by both input paths. */
final class BlockPicking {
    private record Entry(Plugin owner, BiFunction<Player, Block, ItemStack> picker) {}
    private final List<Entry> entries = new ArrayList<>();
    void add(Plugin owner, BiFunction<Player, Block, ItemStack> picker) { entries.add(new Entry(owner, picker)); }
    void remove(Plugin owner) { entries.removeIf(entry -> entry.owner == owner); }
    boolean empty() { return entries.isEmpty(); }

    /** True when Core consumed the request. Stale or out-of-range network requests are discarded. */
    boolean pick(Player player, UUID expectedWorld, int x, int y, int z) {
        var world = player.getWorld();
        if (!player.isOnline() || !world.getUID().equals(expectedWorld)) return true;
        GameMode mode = player.getGameMode();
        if (mode != GameMode.CREATIVE && mode != GameMode.SURVIVAL) return false;
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return true;
        var eye = player.getEyeLocation();
        double dx = eye.getX() - Math.clamp(eye.getX(), x, x + 1d);
        double dy = eye.getY() - Math.clamp(eye.getY(), y, y + 1d);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), z, z + 1d);
        if (dx * dx + dy * dy + dz * dz > 36) return true;
        var block = world.getBlockAt(x, y, z);
        for (var entry : List.copyOf(entries)) {
            if (!entry.owner.isEnabled()) continue;
            ItemStack item;
            try { item = entry.picker.apply(player, block); }
            catch (RuntimeException | LinkageError failure) {
                ProviderFailures.report("BlockLooks", entry.owner.getName(), "pick", failure);
                continue;
            }
            if (item == null) continue;
            var inv = player.getInventory();
            int hand = inv.getHeldItemSlot();
            if (mode == GameMode.CREATIVE) inv.setItem(hand, item.clone());
            else {
                var contents = inv.getStorageContents();
                if (item.isSimilar(contents[hand])) return true;
                for (int i = 0; i < contents.length; i++) {
                    if (!item.isSimilar(contents[i])) continue;
                    inv.setItem(i, contents[hand]);
                    inv.setItem(hand, contents[i]);
                    break;
                }
            }
            return true;
        }
        return false;
    }
}
