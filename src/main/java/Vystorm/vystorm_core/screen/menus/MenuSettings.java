package Vystorm.vystorm_core.screen.menus;

import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The command-menus part of config.yml. Pure: read once per load or reload. Every menu is on by default, and so are
 * the buttons that open a plugin's own window ({@code command-menus.own-windows}).
 */
record MenuSettings(Map<String, Boolean> menus, boolean namespaced, boolean logCommands, boolean ownWindows) {
    static final String OWN_WINDOWS = "command-menus.own-windows";

    /** The shape of VystormScreensBridge 1.0.0's config.yml ({@code command-menus.<Plugin>.enabled} ...) for {@code menus}: tests. */
    static MenuSettings read(ConfigurationSection config, java.util.List<CommandMenu> menus) {

        Map<String, Boolean> switches = new LinkedHashMap<>();
        for (CommandMenu menu : menus) switches.put(menu.plugin(), config.getBoolean(menu.configPath() + ".enabled", true));
        return new MenuSettings(Map.copyOf(switches), config.getBoolean("command-menus.namespaced-commands", true),
                config.getBoolean("command-menus.log-commands", false), config.getBoolean(OWN_WINDOWS, true));
    }

    /**
     * An add-on's config.yml (VystormMenus-EssentialsX): one menu, its switch is {@code enabled}; the other keys
     * without the {@code command-menus.} prefix.
     */
    static MenuSettings addon(ConfigurationSection config, CommandMenu menu) {
        return new MenuSettings(Map.of(menu.plugin(), config.getBoolean("enabled", true)), config.getBoolean("namespaced-commands", true),
                config.getBoolean("log-commands", false), config.getBoolean("own-windows", true));
    }

    boolean enabled(CommandMenu menu) { return menus.getOrDefault(menu.plugin(), true); }

    /** The action is shown under these settings: own-window buttons only while {@code own-windows} is on. */
    boolean shows(CommandAction action) { return ownWindows || !action.window(); }
}
