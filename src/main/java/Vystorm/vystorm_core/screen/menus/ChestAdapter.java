package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * What a Vystorm menu add-on knows about one plugin's chest menus (since 0.90.0, capability {@code menu-addons}):
 * the plugin's name as in its plugin.yml and the holder classes of its menus. Register it with
 * {@code api.gui().screens().chestAdapter(addon, adapter)}; Core then shows that plugin's chest menus as Vystorm
 * Screens with the add-on's own switches, and Core's general menu bridge leaves them alone.
 *
 * <p>An empty holder list means the plugin's menus have no holder of their own (it tracks open menus per player), so
 * every container menu it opens counts. The holder chain includes superclasses and interfaces, so an interface such
 * as SuperiorSkyblock2's {@code MenuView} works as one entry.
 *
 * <p>Tile hints (optional): {@link #navigation} names the plugin's own paging and back buttons that Core's word list
 * does not know, {@link #fillers} the item types the plugin uses as unnamed background (glass panes are always
 * background), {@link #hiddenNames} tile names that are decoration only.
 *
 * @param plugin      the target plugin's name ({@code DeluxeMenus})
 * @param holders     fully qualified holder class or interface names ({@code com.extendedclip.deluxemenus.menu.MenuHolder})
 * @param navigation  tile name (plain text, lower case) to navigation kind ({@code next}, {@code previous}, {@code back}, {@code close})
 * @param fillers     item type names whose tiles count as background when their name is blank
 * @param hiddenNames tile names (plain text, lower case) that count as background
 */
public record ChestAdapter(String plugin, List<String> holders, Map<String, String> navigation, List<String> fillers, List<String> hiddenNames) {
    /** The navigation kinds of {@link #navigation}. */
    public static final List<String> KINDS = List.of("next", "previous", "back", "close");

    public ChestAdapter {
        Objects.requireNonNull(plugin, "plugin");
        if (plugin.isBlank()) throw new IllegalArgumentException("plugin name");
        holders = List.copyOf(holders);
        Map<String, String> nav = new LinkedHashMap<>();
        navigation.forEach((name, kind) -> {
            String k = kind.toLowerCase(Locale.ROOT);
            if (!KINDS.contains(k)) throw new IllegalArgumentException("navigation kind " + kind);
            nav.put(name.strip().toLowerCase(Locale.ROOT), k);
        });
        navigation = Map.copyOf(nav);
        fillers = fillers.stream().map(f -> f.strip().toUpperCase(Locale.ROOT)).toList();
        hiddenNames = hiddenNames.stream().map(n -> n.strip().toLowerCase(Locale.ROOT)).toList();
    }

    /** Holder classes only, no tile hints. */
    public ChestAdapter(String plugin, List<String> holders) { this(plugin, holders, Map.of(), List.of(), List.of()); }

    /** Convenience: {@code ChestAdapter.of("DeluxeMenus", "com.extendedclip.deluxemenus.menu.MenuHolder")}. */
    public static ChestAdapter of(String plugin, String... holders) { return new ChestAdapter(plugin, List.of(holders)); }

    /** This adapter with tiles named {@code names} (any case, colours ignored) shown as the navigation {@code kind}. @since 0.90.0 */
    public ChestAdapter navigation(String kind, String... names) {
        Map<String, String> nav = new LinkedHashMap<>(navigation);
        for (String name : names) nav.put(name, kind);
        return new ChestAdapter(plugin, holders, nav, fillers, hiddenNames);
    }

    /** This adapter with unnamed tiles of these item types ({@code BLACK_STAINED_GLASS}) drawn as background. @since 0.90.0 */
    public ChestAdapter fillers(String... itemTypes) {
        List<String> all = new ArrayList<>(fillers);
        all.addAll(List.of(itemTypes));
        return new ChestAdapter(plugin, holders, navigation, all, hiddenNames);
    }

    /** This adapter with tiles named exactly {@code names} (decoration) drawn as background. @since 0.90.0 */
    public ChestAdapter hiddenNames(String... names) {
        List<String> all = new ArrayList<>(hiddenNames);
        all.addAll(List.of(names));
        return new ChestAdapter(plugin, holders, navigation, fillers, all);
    }

    boolean owns(String owner) { return plugin.equalsIgnoreCase(owner); }

    /** True when a menu of {@code owner} whose holder type chain is {@code chain} is one of this plugin's menus. */
    boolean matches(String owner, List<String> chain) {
        if (!owns(owner)) return false;
        if (holders.isEmpty()) return true;
        for (String type : chain) if (holders.contains(type)) return true;
        return false;
    }

    /** The tile is background: an unnamed tile of a filler type or a decoration name. */
    boolean hides(String itemType, String plainName) {
        String name = plainName == null ? "" : plainName.strip().toLowerCase(Locale.ROOT);
        if (name.isEmpty() && itemType != null && fillers.contains(itemType)) return true;
        return !name.isEmpty() && hiddenNames.contains(name);
    }

    /** The navigation kind this adapter gives a tile name, or null. */
    Navigation navigationOf(String plainName) {
        if (plainName == null) return null;
        String kind = navigation.get(plainName.strip().toLowerCase(Locale.ROOT));
        return kind == null ? null : Navigation.valueOf(kind.toUpperCase(Locale.ROOT));
    }

    /** Where VystormScreensBridge 1.0.0 kept this plugin's switch and title list (read once by the migration). */
    String configPath() { return "plugins." + plugin; }
}
