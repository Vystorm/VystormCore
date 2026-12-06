package Vystorm.vystorm_core.hub;

import Vystorm.vystorm_core.hub.internal.HubRegistry;
import Vystorm.vystorm_core.hub.internal.HubScreen;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Shared inventory hub. Call on the server thread. */
public final class Hub {
    private Hub() {}

    public static String tab(Plugin owner, HubTab tab) {
        return HubRegistry.INSTANCE.tab(owner, tab);
    }

    public static boolean removeTab(Plugin owner, String id) {
        return HubRegistry.INSTANCE.removeTab(owner, id);
    }

    public static void sidebar(Plugin owner, HubSidebar sidebar) {
        HubRegistry.INSTANCE.sidebar(owner, sidebar);
    }

    public static void open(Player p, String tabId) {
        HubScreen.open(p, tabId);
    }

    public static List<String> tabs() {
        return HubRegistry.INSTANCE.tabs();
    }

    public static void refresh(Player p) {
        HubScreen.refresh(p, null);
    }

    public static void refresh(Player p, String tabId) {
        if (tabId != null) HubScreen.refresh(p, tabId);
    }

    /** The hub compass part; see {@link HubItemInterface}. */
    public static HubItemInterface item() {
        return HubItemInterface.DEFAULT;
    }

    public static void removeAll(Plugin owner) {
        HubRegistry.INSTANCE.removeAll(owner);
    }
}
