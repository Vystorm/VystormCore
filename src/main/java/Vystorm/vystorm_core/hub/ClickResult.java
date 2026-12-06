package Vystorm.vystorm_core.hub;

import org.bukkit.inventory.ItemStack;

/** When handled, Core sets the Bukkit cursor to newCursor (null clears it). */
public record ClickResult(boolean handled, ItemStack newCursor) {}
