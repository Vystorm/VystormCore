package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.hub.*;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Server-thread registry. Menu callbacks recheck ownership and visibility before invoking providers. */
public final class HubRegistry {
    public static final HubRegistry INSTANCE = new HubRegistry();
    public record Entry(Plugin owner, HubTab tab) {}
    private final Map<String, Entry> entries = new HashMap<>();
    private long revision;
    public long revision() { return revision; }
    private Plugin sidebarOwner;
    private HubSidebar sidebar;

    private static String key(Plugin owner, String id) {
        return owner.getName().toLowerCase(Locale.ROOT) + ":" + id;
    }

    public String tab(Plugin owner, HubTab tab) {
        if (!owner.isEnabled()) throw new IllegalStateException("Disabled tab owner");
        String key = key(owner, tab.id());
        revision++;
        entries.put(key, new Entry(owner, tab));
        return key;
    }

    public boolean removeTab(Plugin owner, String id) {
        String key = id.contains(":") ? id : key(owner, id);
        var entry = entries.get(key);
        if (entry == null || entry.owner != owner) return false;
        entries.remove(key);
        revision++;
        return true;
    }

    public List<String> tabs() {
        return entries.keySet().stream().filter(k -> entries.get(k).owner.isEnabled())
                .sorted(Comparator.<String>comparingInt(k -> entries.get(k).tab.order()).thenComparing(k -> k)).toList();
    }

    public Entry entry(String key, Player player) {
        Entry e = entries.get(key);
        if (e == null || !e.owner.isEnabled()) return null;
        try { return e.tab.visible().test(player) ? e : null; }
        catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("Hub", key, "visible", failure);
            return null;
        }
    }

    public List<String> visible(Player p) {
        return tabs().stream().filter(k -> entry(k, p) != null).toList();
    }

    public void sidebar(Plugin owner, HubSidebar provider) {
        if (!owner.isEnabled()) throw new IllegalStateException("Disabled sidebar owner");
        Objects.requireNonNull(provider);
        ProviderFailures.replaced("Hub", "sidebar", sidebarOwner, owner);
        sidebarOwner = owner;
        sidebar = provider;
    }

    public HubSidebar sidebar() {
        return sidebarOwner != null && sidebarOwner.isEnabled() ? sidebar : null;
    }

    public void removeAll(Plugin owner) {
        if (entries.values().removeIf(e -> e.owner == owner)) revision++;
        if (sidebarOwner == owner) {
            sidebarOwner = null;
            sidebar = null;
        }
    }
}
