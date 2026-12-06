package Vystorm.vystorm_core.hub;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Manager part available through api.gui().hub(). All calls run on the server thread. */
public interface HubInterface {
    HubInterface DEFAULT = new HubInterface() {};

    default String tab(Plugin owner, HubTab tab) {
        return Hub.tab(owner, tab);
    }

    default boolean removeTab(Plugin owner, String id) {
        return Hub.removeTab(owner, id);
    }

    default void sidebar(Plugin owner, HubSidebar sidebar) {
        Hub.sidebar(owner, sidebar);
    }

    default void open(Player p, String tabId) {
        Hub.open(p, tabId);
    }

    default List<String> tabs() {
        return Hub.tabs();
    }

    /** Redraw this viewer's open hub in place on the server thread. */
    default void refresh(Player p) {
        Hub.refresh(p);
    }

    /** Redraw only when the given fully qualified tab is selected. */
    default void refresh(Player p, String tabId) {
        Hub.refresh(p, tabId);
    }

    /** The hub compass in the hotbar; plugins can suppress it per player while they need the slot. */
    default HubItemInterface item() {
        return Hub.item();
    }

    default void removeAll(Plugin owner) {
        Hub.removeAll(owner);
    }
}
