package Vystorm.vystorm_core.screen.internal;

import java.util.ArrayList;
import java.util.List;

/**
 * Slot layout of one HUD dock side (since 0.82.0). Tiles stack from the top in the given order; a tile of n slots takes
 * n consecutive slots. A tile that does not fit into the remaining slots is left out (overflow) and the next, smaller
 * tile may still fit. Pure.
 */
public final class DockLayout {
    private DockLayout() {}

    public record Item(String key, int slots) {}

    public record Placement(String key, int slot, int slots) {}

    public record Result(List<Placement> placed, List<String> overflow) {}

    public static Result place(List<Item> items, int capacity) {
        List<Placement> placed = new ArrayList<>();
        List<String> overflow = new ArrayList<>();
        int next = 0;
        for (Item item : items) {
            if (item.slots() >= 1 && item.slots() <= capacity - next) {
                placed.add(new Placement(item.key(), next, item.slots()));
                next += item.slots();
            } else {
                overflow.add(item.key());
            }
        }
        return new Result(List.copyOf(placed), List.copyOf(overflow));
    }
}
