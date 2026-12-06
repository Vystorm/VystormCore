package Vystorm.vystorm_core.hub;

import java.util.List;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * The selected tab's body during render. Query dimensions on each render as the chest and screen
 * have different capacities. Cell coordinates start at zero. Grid clicks supply the index in the list.
 * Use this canvas only during its render callback.
 */
public interface HubCanvas {
    int width();
    int height();
    void grid(int x, int y, int columns, List<ItemStack> items, BiConsumer<Integer, ClickType> click);
    void label(int x, int y, Component text);
    void button(int x, int y, Component label, Runnable click);
    void statLine(int x, int y, Component label, Component value);
}
