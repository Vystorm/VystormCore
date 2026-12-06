package Vystorm.vystorm_core.screen;

import java.util.List;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Server-thread crafting provider. The grid is the live nine-slot top, with a physical stride of three. */
public interface TerminalCrafting {
    record Recipe(String key, ItemStack icon, Component name, String searchText) {
        public Recipe { icon = icon.clone(); }
        public ItemStack icon() { return icon.clone(); }
    }
    enum Operation { FILL, CRAFT_MAX, GOAL, RESULT_ONCE, RESULT_MAX }
    int width(Player p);
    List<Recipe> recipes(Player p);
    long count(Player p, Inventory grid, String key);
    ItemStack result(Player p, Inventory grid);
    /** Resolve result operations from the live matrix (null key). Complete once with committed units on the server thread. */
    void act(Player p, Inventory grid, String key, Operation op, IntConsumer done);
}
