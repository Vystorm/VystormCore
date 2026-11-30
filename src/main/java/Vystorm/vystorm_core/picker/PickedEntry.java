package Vystorm.vystorm_core.picker;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.panel.PanelSession;
import org.bukkit.inventory.ItemStack;

/**
 * The choice of Core's item or registry picker (0.74.0).
 *
 * @param entry   the registry entry ({@code minecraft:diamond_sword}, {@code minecraft:speed})
 * @param item    items: a copy of what to give (one item; a stack taken from the inventory keeps its name, enchantments
 *                and other data); null for other kinds
 * @param amount  items: how many (1 to the pick's maximum); 0 for other kinds
 * @param level   effects and enchantments: the level, from 1 (the game's amplifier is {@code level - 1}); 0 otherwise
 * @param seconds effects: the duration in seconds, or {@link EntryPick#INFINITE}; 0 otherwise
 * @param session the calling panel's session values, as for the player picker
 * @since 0.74.0
 */
public record PickedEntry(RegistryEntry entry, ItemStack item, int amount, int level, int seconds, PanelSession session) {
    /** Items: a copy of the item with the chosen amount (may be more than one stack). */
    public ItemStack stack() {
        if (item == null) return null;
        ItemStack copy = item.clone();
        copy.setAmount(Math.max(1, Math.min(amount, copy.getMaxStackSize())));
        return copy;
    }
}
