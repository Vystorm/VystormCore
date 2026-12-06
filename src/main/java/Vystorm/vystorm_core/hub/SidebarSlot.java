package Vystorm.vystorm_core.hub;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;

/** Empty slots display their placeholder icon. Ordered row by row. */
public record SidebarSlot(String id, Component label, ItemStack item, ItemStack placeholderIcon) {}
