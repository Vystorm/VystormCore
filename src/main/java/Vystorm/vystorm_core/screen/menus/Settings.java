package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The settings of one judge of chest menus as values: Core's general menu bridge ({@link #core}, section
 * {@code menu-bridge} of Core's config.yml) or one chest add-on ({@link #addon}, the add-on's config.yml). Pure: read
 * once per load or reload. {@code adapters} are the adapters these settings know (the add-on's own one, none for Core).
 */
record Settings(List<ChestAdapter> adapters, Map<String, Boolean> plugins, Map<String, List<String>> excludeTitles, boolean otherPlugins,
                List<String> otherExcludeTitles, List<String> alwaysChest, boolean learnStorage, boolean logDecisions,
                boolean chestForInputWindows, List<String> inputWindowTitles, boolean formatText, boolean tooltipDetails,
                Set<String> switchedOn) {

    static final List<String> DEFAULT_ALWAYS_CHEST = List.of("PlayerVaults", "PlayerVaultsX", "Shopkeepers", "AxVaults",
            "Backpacks", "MinePacks", "InvSeePlusPlus", "OpenInv");

    /**
     * Title parts of windows where players put items in from their own inventory (EssentialsX /disposal, CMI dispose,
     * ender chest and invsee windows, kit editors, backpacks, "sell item" windows). Matched in every plugin.
     */
    static final List<String> DEFAULT_INPUT_TITLES = List.of("disposal", "dispose", "trash", "garbage", "ender chest",
            "enderchest", "invsee", "kit editor", "kiteditor", "edit kit", "kit edit", "create kit", "backpack", "sell item");

    /**
     * The shape of VystormScreensBridge 1.0.0's single config.yml with the given adapters ({@code plugins.<Plugin>.*},
     * {@code other-plugins.*}): the decision tests and the migration read it.
     */
    static Settings read(ConfigurationSection config, List<ChestAdapter> adapters) {
        Map<String, Boolean> plugins = new LinkedHashMap<>();
        Map<String, List<String>> titles = new LinkedHashMap<>();
        for (ChestAdapter adapter : adapters) {
            plugins.put(adapter.plugin(), config.getBoolean(adapter.configPath() + ".enabled", true));
            titles.put(adapter.plugin(), lower(config.getStringList(adapter.configPath() + ".exclude-titles")));
        }
        List<String> always = config.isList("always-chest") ? config.getStringList("always-chest") : DEFAULT_ALWAYS_CHEST;
        return new Settings(List.copyOf(adapters), plugins, titles, config.getBoolean("other-plugins.enabled", true),
                lower(config.getStringList("other-plugins.exclude-titles")), List.copyOf(always),
                config.getBoolean("learn-storage-menus", true), config.getBoolean("log-decisions", false),
                config.getBoolean("chest-for-input-windows", true),
                lower(config.isList("input-window-titles") ? config.getStringList("input-window-titles") : DEFAULT_INPUT_TITLES),
                config.getBoolean("format-text", true), config.getBoolean("tooltip-details", true), null);
    }

    /**
     * Core's general menu bridge: section {@code menu-bridge} of Core's config.yml. Owner decision for 0.90.0: off by
     * default, switched on per plugin ({@code plugins.<Plugin>: true}); only those plugins' chest menus are judged.
     * {@code exclude-titles}, {@code always-chest} and the shared keys apply to them. No adapters: a plugin with an
     * add-on is the add-on's.
     */
    static Settings core(ConfigurationSection section) {
        ConfigurationSection s = section == null ? new org.bukkit.configuration.MemoryConfiguration() : section;
        List<String> always = s.isList("always-chest") ? s.getStringList("always-chest") : DEFAULT_ALWAYS_CHEST;
        Set<String> on = new java.util.HashSet<>();
        ConfigurationSection plugins = s.getConfigurationSection("plugins");
        if (plugins != null) for (String name : plugins.getKeys(false)) if (plugins.getBoolean(name, false)) on.add(name.toLowerCase(Locale.ROOT));
        return new Settings(List.of(), Map.of(), Map.of(), true, lower(s.getStringList("exclude-titles")),
                List.copyOf(always), s.getBoolean("learn-storage-menus", true), s.getBoolean("log-decisions", false),
                s.getBoolean("chest-for-input-windows", true),
                lower(s.isList("input-window-titles") ? s.getStringList("input-window-titles") : DEFAULT_INPUT_TITLES),
                s.getBoolean("format-text", true), s.getBoolean("tooltip-details", true), Set.copyOf(on));
    }

    /** Whether these settings judge {@code owner}'s menus at all: Core's bridge only for plugins switched on. */
    boolean switchedOn(String owner) {
        return switchedOn == null || (owner != null && switchedOn.contains(owner.toLowerCase(Locale.ROOT)));
    }

    /**
     * An add-on's config.yml (VystormMenus-DeluxeMenus): only its own adapter. {@code enabled} and
     * {@code exclude-titles} count for all of the target's menus, also those without its known holder class (they
     * follow the "other plugins" rules, but with the add-on's own switch and title list).
     */
    static Settings addon(ConfigurationSection config, ChestAdapter adapter) {
        boolean enabled = config.getBoolean("enabled", true);
        List<String> excluded = lower(config.getStringList("exclude-titles"));
        return new Settings(List.of(adapter), Map.of(adapter.plugin(), enabled), Map.of(adapter.plugin(), excluded), enabled, excluded, List.of(),
                config.getBoolean("learn-storage-menus", true), config.getBoolean("log-decisions", false),
                config.getBoolean("chest-for-input-windows", true),
                lower(config.isList("input-window-titles") ? config.getStringList("input-window-titles") : DEFAULT_INPUT_TITLES),
                config.getBoolean("format-text", true), config.getBoolean("tooltip-details", true), null);
    }

    /** The adapter these settings know for {@code owner}, or null. */
    ChestAdapter adapter(String owner) {
        for (ChestAdapter adapter : adapters) if (adapter.owns(owner)) return adapter;
        return null;
    }

    private static List<String> lower(List<String> values) {
        List<String> result = new ArrayList<>();
        for (String value : values) if (value != null && !value.isBlank()) result.add(value.toLowerCase(Locale.ROOT).trim());
        return List.copyOf(result);
    }

    boolean enabled(ChestAdapter adapter) { return plugins.getOrDefault(adapter.plugin(), true); }

    boolean alwaysChest(String owner) {
        for (String name : alwaysChest) if (name.equalsIgnoreCase(owner)) return true;
        return false;
    }

    /** A title part from the list counts when the plain title contains it (case ignored). */
    static boolean titleListed(List<String> parts, String plainTitle) {
        String title = plainTitle == null ? "" : plainTitle.toLowerCase(Locale.ROOT);
        for (String part : parts) if (title.contains(part)) return true;
        return false;
    }
}
