package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.hub.*;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** Snapshot of the displayed provider and IDs, shared by every inventory presentation. */
public record SidebarView(HubSidebar provider, List<SidebarSlot> slots) {
    public static final SidebarView EMPTY = new SidebarView(null, List.of());

    public static SidebarView read(HubRegistry registry, Player p) {
        HubSidebar provider = registry.sidebar();
        if (provider == null) return EMPTY;
        return snapshot(provider,p);
    }

    static SidebarView forHub(HubRegistry registry, Player p) {
        var view = read(registry,p);
        return view.slots().isEmpty() ? snapshot(VanillaEquipment.INSTANCE,p) : view;
    }

    private static SidebarView snapshot(HubSidebar provider, Player p) {
        try {
            var slots = provider.slots(p).stream().limit(12).map(s -> new SidebarSlot(s.id(), s.label(),
                    copy(s.item()), copy(s.placeholderIcon()))).toList();
            return new SidebarView(provider, slots);
        } catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("Hub", "sidebar", "slots", failure);
            return EMPTY;
        }
    }

    private static ItemStack copy(ItemStack stack) { return stack == null ? null : stack.clone(); }

    public void click(HubRegistry registry, Player p, int index, ClickType type) {
        if (provider == null || index < 0 || index >= slots.size()) return;
        if (provider == VanillaEquipment.INSTANCE) {
            if (!read(registry,p).slots().isEmpty()) return;
        } else if (registry.sidebar() != provider) return;
        try {
            String id = slots.get(index).id();
            ItemStack cursor = p.getItemOnCursor();
            if (HubItem.marked(cursor)) return;
            if (provider.slots(p).stream().noneMatch(s -> id.equals(s.id())
                    && (provider != VanillaEquipment.INSTANCE || java.util.Objects.equals(slots.get(index).item(), s.item())))) return;
            var result = provider.click(p, id, copy(cursor), type);
            if (result != null && result.handled()) p.setItemOnCursor(result.newCursor());
        } catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("Hub", "sidebar", "click", failure);
        }
    }
}
