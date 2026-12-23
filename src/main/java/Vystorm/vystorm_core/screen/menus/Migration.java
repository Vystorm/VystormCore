package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Takes over the choices a server made in VystormScreensBridge 1.0.0, which had every adapter and every command menu
 * in one config.yml (plugins/VystormScreensBridge). Since 0.90.0 that plugin's general part lives in Core (section
 * {@code menu-bridge}) and the rest in one add-on per target. Core copies its part once ({@link #core}); each add-on's
 * part is copied once when the add-on registers ({@link #chest}, {@link #command}). Only keys the old file really has
 * are copied, so the new defaults stay for the rest. Pure: values in, values out.
 */
final class Migration {
    private Migration() {}

    /** Name of the base plugin's data folder. */
    static final String BASE = "VystormScreensBridge";

    /** Keys a chest add-on copies from the top level of the old file (same name in the add-on). */
    static final List<String> CHEST_SHARED = List.of("chest-for-input-windows", "input-window-titles", "format-text", "tooltip-details",
            "learn-storage-menus", "log-decisions");

    /**
     * Core's {@code menu-bridge} values from 1.0.0's file, key in that section -> value. Its "other plugins" switch is
     * NOT taken over: since 0.90.0 Core bridges no plugin until an admin switches it on (owner decision).
     */
    static Map<String, Object> core(ConfigurationSection old) {
        Map<String, Object> values = new LinkedHashMap<>();
        copy(old, "other-plugins.exclude-titles", "exclude-titles", values);
        copy(old, "always-chest", "always-chest", values);
        for (String key : CHEST_SHARED) copy(old, key, key, values);
        return values;
    }

    /** The add-on's config values from 1.0.0's file, add-on key -> value; empty when the old file set nothing. */
    static Map<String, Object> chest(ConfigurationSection old, ChestAdapter adapter) {
        Map<String, Object> values = new LinkedHashMap<>();
        copy(old, adapter.configPath() + ".enabled", "enabled", values);
        copy(old, adapter.configPath() + ".exclude-titles", "exclude-titles", values);
        for (String key : CHEST_SHARED) copy(old, key, key, values);
        return values;
    }

    /** Same for a command menu: its switch and the three shared command-menu keys. */
    static Map<String, Object> command(ConfigurationSection old, CommandMenu menu) {
        Map<String, Object> values = new LinkedHashMap<>();
        copy(old, menu.configPath() + ".enabled", "enabled", values);
        copy(old, "command-menus.own-windows", "own-windows", values);
        copy(old, "command-menus.namespaced-commands", "namespaced-commands", values);
        copy(old, "command-menus.log-commands", "log-commands", values);
        return values;
    }

    /** The learned storage menus of this target ({@code owner|holder|title}, owner case ignored). */
    static List<String> learned(List<String> oldLearned, ChestAdapter adapter) {
        List<String> mine = new ArrayList<>();
        String prefix = adapter.plugin().toLowerCase(java.util.Locale.ROOT) + "|";
        for (String key : oldLearned) if (key != null && key.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) mine.add(key);
        return mine;
    }

    private static void copy(ConfigurationSection old, String from, String to, Map<String, Object> values) {
        if (old == null || !old.isSet(from) || old.isConfigurationSection(from)) return;
        values.put(to, old.isList(from) ? List.copyOf(old.getList(from)) : old.get(from));
    }
}
