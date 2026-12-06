package Vystorm.vystorm_core.screen;

import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;

/** A provider-backed storage terminal. All provider calls run on the server thread. */
public final class StorageTerminal {
    private final Actions actions;

    private final TerminalCrafting crafting;
    public StorageTerminal(Actions actions) { this(actions,null); }
    public StorageTerminal(Actions actions, TerminalCrafting crafting) {
        this.actions = Objects.requireNonNull(actions);
        this.crafting = crafting;
    }
    public TerminalCrafting crafting() { return crafting; }
    public Actions actions() { return actions; }

    /** Move both real endpoints atomically, then call done once on the main thread (zero on refusal). */
    public interface Actions {
        Stock stock(org.bukkit.entity.Player p);
        void withdraw(org.bukkit.entity.Player p, String key, int requested, boolean toInventory, java.util.function.IntConsumer done);
        /** Slot -1 is the live cursor. Slots 0 through 35 are Bukkit player storage indices. */
        void deposit(org.bukkit.entity.Player p, int slot, int requested, java.util.function.IntConsumer done);
        void entryAction(org.bukkit.entity.Player p, String key);
        void side(org.bukkit.entity.Player p, String id);
        void chest(org.bukkit.entity.Player p);
    }

    public record Entry(String key, ItemStack icon, Component name, long amount, String category, List<Component> lore) {
        public Entry {
            Objects.requireNonNull(key);
            Objects.requireNonNull(name);
            icon = icon.clone();
            lore = List.copyOf(lore);
        }
        public ItemStack icon() { return icon.clone(); }
    }

    public record Capacity(Component label, long used, long max, String usedText, String maxText) {}

    public record Side(String id, ItemStack icon, Component label) {
        public Side {
            Objects.requireNonNull(id);
            icon = icon.clone();
        }
        public ItemStack icon() { return icon.clone(); }
    }

    public record Stock(Component title, List<Entry> entries, List<String> categories, Capacity capacity, List<Side> sides) {
        public Stock {
            entries = List.copyOf(entries);
            categories = List.copyOf(categories);
            sides = List.copyOf(sides);
            if (entries.stream().map(Entry::key).distinct().count() != entries.size()
                    || sides.stream().map(Side::id).distinct().count() != sides.size()
                    || categories.stream().distinct().count() != categories.size())
                throw new IllegalArgumentException("Duplicate terminal key");
        }
    }
}
