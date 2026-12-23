package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Core's menu bridge and the menu add-ons (0.90.0): the general bridge that shows the chest menus of every plugin
 * without an add-on as Vystorm Screens (section {@code menu-bridge} of Core's config.yml, {@code /vadmin menubridge}),
 * and the registrations of the add-ons ({@link ChestAdapter}: one plugin's chest menus with the add-on's switches;
 * {@link CommandMenu}: a menu for a plugin that only has commands). Formerly the plugin VystormScreensBridge.
 *
 * <p>Precedence: a target with a registered, enabled chest add-on is never judged by the general bridge (decision
 * {@code add-on}); the add-on's bridge judges only its target. Every add-on is released with its plugin.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version. Server thread.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class MenuAddonsRuntime {
    /** Permission of {@code /vadmin menubridge} and of the add-ons' admin commands (status, reload, forget). */
    public static final String ADMIN = "vystormbridge.admin";
    /** Subcommands of {@code /vadmin menubridge}. */
    public static final List<String> SUBCOMMANDS = List.of("menu", "on", "off", "status", "reload", "forget");
    /** Core's panel with one switch per plugin ({@code /vadmin menubridge}). */
    static final String PANEL = "menu-bridge";
    /** Permission of the switch menu (the same as {@code /vadmin}). */
    static final String CORE_ADMIN = "vystorm_core.admin";
    /** Marker in an add-on's data folder: VystormScreensBridge 1.0.0's settings were looked at once. */
    static final String IMPORTED = ".screensbridge-imported";

    private static volatile MenuAddonsRuntime instance;

    private final JavaPlugin core;
    private final API api;
    private final ChestMenus.Memory memory;
    private final MenuTexts texts;
    private volatile Settings settings;
    private final ChestMenus general;
    private final Map<String, AdapterReg> adapters = new ConcurrentHashMap<>();
    private final Map<String, MenuReg> menus = new ConcurrentHashMap<>();

    private record AdapterReg(Plugin addon, ChestAdapter adapter, ChestMenus chests, Settings[] settings) {}

    private record MenuReg(Plugin addon, CommandMenu menu, CommandMenuService service, MenuSettings[] settings) {}

    private MenuAddonsRuntime(JavaPlugin core, API api) {
        this.core = core;
        this.api = api;
        this.texts = new MenuTexts(null, Localization.get().core());
        this.memory = new ChestMenus.Memory(new File(core.getDataFolder(), "menu-bridge/learned.yml"));
        this.general = new ChestMenus(core, api, texts, () -> settings, owner -> true, this::covered, memory, true);
    }

    /** Core start: settings, the 1.0.0 import, learned menus, the general bridge. */
    public static void start(JavaPlugin core, API api) {
        MenuAddonsRuntime runtime = new MenuAddonsRuntime(core, api);
        runtime.importBase(new File(core.getDataFolder().getParentFile(), Migration.BASE));
        runtime.memory.load();
        runtime.configure(core.getConfig());
        runtime.general.install();
        instance = runtime;
        // the old plugin would judge menus a second time: one line for the admin
        Bukkit.getScheduler().runTask(core, () -> {
            Plugin old = Bukkit.getPluginManager().getPlugin(Migration.BASE);
            if (old != null && old.isEnabled())
                core.getLogger().warning(Migration.BASE + " is no longer needed: its menus are part of Vystorm Core since 0.90.0 (menu-bridge in config.yml). Remove its jar; plugin-specific menus come as VystormMenus add-ons.");
        });
    }

    /** Core stop. */
    public static void stop() {
        MenuAddonsRuntime runtime = instance;
        if (runtime == null) return;
        runtime.general.close();
        runtime.memory.save(runtime.core.getLogger());
        if (runtime.panelRegistered) {
            try { Panels.of(runtime.core).unregister(PANEL); } catch (RuntimeException | LinkageError ignored) { /* Core's panels already gone */ }
        }
        instance = null;
    }

    /** Core's config was reloaded. */
    public static void reload(ConfigurationSection config) {
        MenuAddonsRuntime runtime = instance;
        if (runtime != null) runtime.configure(config);
    }

    /** A plugin was disabled: its add-on registrations go (its bridge and panels are released by Core's lifecycle). */
    public static void release(Plugin plugin) {
        MenuAddonsRuntime runtime = instance;
        if (runtime == null || plugin == null) return;
        runtime.adapters.values().removeIf(reg -> reg.addon() == plugin);
        runtime.menus.values().removeIf(reg -> reg.addon() == plugin);
    }

    static MenuAddonsRuntime get() { return instance; }

    private void configure(ConfigurationSection config) {
        settings = Settings.core(config == null ? null : config.getConfigurationSection("menu-bridge"));
    }

    Settings settings() { return settings; }

    /** A chest add-on for {@code owner} is registered and enabled: its menus are the add-on's. */
    boolean covered(String owner) {
        AdapterReg reg = adapters.get(owner.toLowerCase(Locale.ROOT));
        return reg != null && reg.addon().isEnabled();
    }

    // ---- registrations (Screens.chestAdapter / commandMenu / reloadMenuAddon) ----

    public static void chestAdapter(Plugin addon, ChestAdapter adapter) {
        MenuAddonsRuntime runtime = require();
        if (!runtime.prepare(addon, adapter.plugin())) return;
        runtime.importOnce(addon, Migration.BASE, old -> Migration.chest(old, adapter),
                learned -> Migration.learned(learned, adapter));
        Settings[] holder = { Settings.addon(addon.getConfig(), adapter) };
        ChestMenus chests = new ChestMenus(addon, runtime.api, runtime.texts, () -> holder[0], adapter::owns, owner -> false, runtime.memory, false);
        AdapterReg old = runtime.adapters.put(adapter.plugin().toLowerCase(Locale.ROOT), new AdapterReg(addon, adapter, chests, holder));
        if (old != null) old.chests().close();
        chests.install();
        runtime.editor(addon, null);
        if (addon instanceof JavaPlugin java) {
            for (String name : java.getDescription().getCommands().keySet()) {
                if (!name.toLowerCase(Locale.ROOT).endsWith("screens")) continue;   // a command menu of the same add-on keeps its own command
                var command = java.getCommand(name);
                if (command != null) { AdapterCommand executor = runtime.new AdapterCommand(addon); command.setExecutor(executor); command.setTabCompleter(executor); }
            }
        }
        addon.getLogger().info("Shader menus for " + adapter.plugin() + (holder[0].enabled(adapter) ? "" : " (switched off in config.yml)"));
    }

    public static void commandMenu(Plugin addon, CommandMenu menu, Map<String, MenuSource> sources) {
        MenuAddonsRuntime runtime = require();
        if (!runtime.prepare(addon, menu.plugin())) return;
        runtime.importOnce(addon, Migration.BASE, old -> Migration.command(old, menu), learned -> List.of());
        MenuSettings[] holder = { MenuSettings.addon(addon.getConfig(), menu) };
        MenuTexts texts = new MenuTexts(Localization.get().register(addon), Localization.get().core());
        CommandMenuService service = new CommandMenuService(addon, () -> holder[0], List.of(menu), runtime.api, texts,
                Sources.live(addon.getLogger(), sources == null ? Map.of() : sources), Player::performCommand, CommandMenuService::installed);
        service.reloader(() -> reloadAddon(addon));
        runtime.menus.put(addon.getName().toLowerCase(Locale.ROOT), new MenuReg(addon, menu, service, holder));
        service.register();
        runtime.editor(addon, menu);
        addon.getLogger().info("Menu for " + menu.plugin() + ": /" + menu.command() + (holder[0].enabled(menu) ? "" : " (switched off in config.yml)"));
    }

    /** Reads the add-on's config.yml again. */
    public static void reloadAddon(Plugin addon) {
        MenuAddonsRuntime runtime = instance;
        if (runtime == null || addon == null) return;
        addon.reloadConfig();
        for (AdapterReg reg : runtime.adapters.values())
            if (reg.addon() == addon) reg.settings()[0] = Settings.addon(addon.getConfig(), reg.adapter());
        for (MenuReg reg : runtime.menus.values())
            if (reg.addon() == addon) reg.settings()[0] = MenuSettings.addon(addon.getConfig(), reg.menu());
    }

    private static MenuAddonsRuntime require() {
        MenuAddonsRuntime runtime = instance;
        if (runtime == null) throw new IllegalStateException("Vystorm Core's menu bridge is not running");
        return runtime;
    }

    /**
     * The target must be installed and enabled; otherwise one console line and the add-on switches itself off. Then the
     * add-on's default config.yml is written.
     */
    private boolean prepare(Plugin addon, String target) {
        if (!CommandMenuService.installed(target)) {
            addon.getLogger().warning(addon.getName() + " is off: " + target + " is not installed. Install " + target + " or remove this jar.");
            Bukkit.getScheduler().runTask(core, () -> { if (addon.isEnabled()) Bukkit.getPluginManager().disablePlugin(addon); });
            return false;
        }
        try { addon.saveDefaultConfig(); } catch (RuntimeException ignored) { /* an add-on without config.yml keeps the defaults */ }
        return true;
    }

    // ---- VystormScreensBridge 1.0.0 ----

    /**
     * Once per add-on (marker {@link #IMPORTED} in its data folder): its part of VystormScreensBridge 1.0.0's
     * config.yml and learned.yml. The old files are only read.
     */
    private void importOnce(Plugin addon, String base, java.util.function.Function<ConfigurationSection, Map<String, Object>> values,
                            java.util.function.Function<List<String>, List<String>> learned) {
        File marker = new File(addon.getDataFolder(), IMPORTED);
        File oldFolder = new File(addon.getDataFolder().getParentFile(), base);
        File oldConfig = new File(oldFolder, "config.yml");
        try {
            if (marker.exists()) return;
            if (oldConfig.isFile()) {
                Map<String, Object> found = values.apply(YamlConfiguration.loadConfiguration(oldConfig));
                List<String> menus = learned.apply(ChestMenus.Memory.read(new File(oldFolder, "learned.yml")));
                if (!found.isEmpty()) {
                    File file = new File(addon.getDataFolder(), "config.yml");
                    YamlConfiguration mine = YamlConfiguration.loadConfiguration(file);
                    found.forEach(mine::set);
                    mine.save(file);
                }
                if (!menus.isEmpty()) memory.add(menus, addon.getLogger());
                if (!found.isEmpty() || !menus.isEmpty())
                    addon.getLogger().info("Took over your settings from " + base + "/config.yml (" + found.size() + " settings, " + menus.size() + " storage menus).");
            }
            addon.getDataFolder().mkdirs();
            Files.writeString(marker.toPath(), "VystormScreensBridge 1.0.0 settings looked at; delete this file to take them over again.\n");
        } catch (IOException | RuntimeException failure) {
            addon.getLogger().warning("Settings of " + base + " not taken over: " + failure.getMessage());
        } finally {
            addon.reloadConfig();
        }
    }

    /** Core's own part of 1.0.0 (other plugins, always-chest, shared keys, learned menus), once. */
    void importBase(File oldFolder) {
        File marker = new File(core.getDataFolder(), "menu-bridge/" + IMPORTED);
        File oldConfig = new File(oldFolder, "config.yml");
        if (marker.exists() || !oldConfig.isFile()) return;
        try {
            Map<String, Object> values = Migration.core(YamlConfiguration.loadConfiguration(oldConfig));
            values.forEach((key, value) -> core.getConfig().set("menu-bridge." + key, value));
            if (!values.isEmpty()) core.saveConfig();
            List<String> learned = ChestMenus.Memory.read(new File(oldFolder, "learned.yml"));
            if (!learned.isEmpty()) {
                List<String> merged = new ArrayList<>(ChestMenus.Memory.read(memory.file()));
                for (String key : learned) if (!merged.contains(key)) merged.add(key);
                memory.learned().clear();
                memory.add(merged, core.getLogger());
            }
            marker.getParentFile().mkdirs();
            Files.writeString(marker.toPath(), "VystormScreensBridge 1.0.0 settings taken over; delete this file to take them over again.\n");
            core.getLogger().info("Took over the menu settings of " + Migration.BASE + " (" + values.size() + " settings, " + learned.size()
                    + " storage menus) into menu-bridge in config.yml. Other plugins' chest menus stay chests until you switch a plugin on: /vadmin menubridge (in game) or /vadmin menubridge on <plugin>.");
        } catch (IOException | RuntimeException failure) {
            core.getLogger().warning("Menu settings of " + Migration.BASE + " not taken over: " + failure.getMessage());
        }
    }

    // ---- config editor ----

    /** The add-on's config.yml in Core's config editor; {@code menu} null for a chest add-on. */
    private void editor(Plugin addon, CommandMenu menu) {
        boolean chest = menu == null;
        try {
            var config = api.settings().config();
            // an add-on with chest menus and a command menu: one file, one switch, registered with the chest part
            boolean alsoChest = !chest && adapters.values().stream().anyMatch(reg -> reg.addon() == addon);
            if (!alsoChest) config.register(addon, "config.yml", () -> reloadAddon(addon));
            var lang = Localization.get().core();
            String p = MenuTexts.PREFIX;
            if (chest) {
                config.feature(addon, "enabled", lang.ref(p + "switch.adapter"), lang.ref(p + "switch.adapter-description"));
                config.feature(addon, "format-text", lang.ref(p + "switch.format-text"), lang.ref(p + "switch.format-text-description"));
                config.feature(addon, "tooltip-details", lang.ref(p + "switch.tooltip-details"), lang.ref(p + "switch.tooltip-details-description"));
                config.feature(addon, "chest-for-input-windows", lang.ref(p + "switch.input-windows"), lang.ref(p + "switch.input-windows-description"));
                config.label(addon, "learn-storage-menus", lang.ref(p + "switch.learn-storage"), lang.ref(p + "switch.learn-storage-description"));
                config.label(addon, "log-decisions", lang.ref(p + "switch.log-decisions"), lang.ref(p + "switch.log-decisions-description"));
            } else {
                var own = Localization.get().bundle(addon);
                String label = own.isPresent() && own.get().has("cmd." + menu.key() + ".switch") ? own.get().ref("cmd." + menu.key() + ".switch") : menu.plugin();
                if (!alsoChest) config.feature(addon, "enabled", label, lang.ref(p + "cmd.switch-description"));
                if (menu.actions().stream().anyMatch(CommandAction::window)) config.feature(addon, "own-windows", lang.ref(p + "cmd.windows-switch"), lang.ref(p + "cmd.windows-switch-description"));
                config.label(addon, "namespaced-commands", lang.ref(p + "cmd.namespaced-switch"), lang.ref(p + "cmd.namespaced-switch-description"));
                config.label(addon, "log-commands", lang.ref(p + "cmd.log-switch"), lang.ref(p + "cmd.log-switch-description"));
            }
        } catch (RuntimeException | LinkageError failure) { addon.getLogger().fine("Config editor not registered: " + failure); }
    }

    // ---- admin ----

    /**
     * {@code /vadmin menubridge [menu|on <plugin>|off <plugin>|status|reload|forget]}; permission checked by the
     * dashboard. Without a subcommand a player gets the switch menu, the console the status.
     */
    public static void handle(CommandSender sender, String[] args) {
        MenuAddonsRuntime runtime = instance;
        MenuTexts texts = new MenuTexts(null, Localization.get().core());
        if (runtime == null) { texts.send(sender, "cmd.unavailable", "plugin", "menu bridge"); return; }
        String sub = args.length < 2 ? (sender instanceof Player ? "menu" : "status") : args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu" -> {
                if (!(sender instanceof Player player) || !runtime.openPanel(player)) runtime.status(sender, texts);
            }
            case "on", "off" -> {
                if (args.length < 3) { texts.send(sender, "usage-core"); return; }
                runtime.switchCommand(sender, texts, args[2], sub.equals("on"));
            }
            case "reload" -> {
                runtime.core.reloadConfig();
                runtime.configure(runtime.core.getConfig());
                runtime.memory.load();
                texts.send(sender, "reloaded");
            }
            case "forget" -> texts.send(sender, "forgotten", "count", runtime.memory.forget(runtime.core.getLogger()));
            case "status" -> runtime.status(sender, texts);
            default -> texts.send(sender, "usage-core");
        }
    }

    private void status(CommandSender sender, MenuTexts texts) {
        texts.send(sender, "status.header");
        Map<String, Integer> others = memory.otherScreens(this::covered);
        List<String> on = new ArrayList<>();
        for (Candidate c : candidates()) if (c.on()) on.add(c.name());
        texts.send(sender, "status.other", "on", on.isEmpty() ? "-" : String.join(", ", on),
                "plugins", others.isEmpty() ? "-" : others.toString());
        for (AdapterReg reg : adapters.values())
            texts.send(sender, "status.addon", "plugin", reg.adapter().plugin(), "addon", reg.addon().getName()
                    + (reg.addon().isEnabled() ? "" : " (" + texts.plain(sender, "state.inactive") + ")"));
        for (MenuReg reg : menus.values())
            texts.send(sender, "status.menu", "plugin", reg.menu().plugin(),
                    "state", texts.plain(sender, reg.settings()[0].enabled(reg.menu()) ? "state.active" : "state.inactive"),
                    "installed", texts.plain(sender, CommandMenuService.installed(reg.menu().plugin()) ? "state.installed" : "state.missing"),
                    "command", reg.menu().command());
        var learned = memory.learned();
        texts.send(sender, "status.learned", "count", learned.size(), "menus", learned.isEmpty() ? "-" : String.join(", ", learned));
    }

    // ---- per-plugin switches (owner decision 0.90.0: off by default, switched on per plugin) ----

    /** One installed plugin in the switch menu. */
    record Candidate(String name, boolean on, String addon, int screens, int chests) {
        int opened() { return screens + chests; }
    }

    /** True when the plugin (its plugin.yml) depends or soft-depends on Vystorm Core: its menus are Core's already. */
    static boolean usesCore(List<String> depend, List<String> softDepend, String coreName) {
        for (List<String> list : java.util.Arrays.asList(depend, softDepend))
            if (list != null) for (String name : list) if (name != null && name.equalsIgnoreCase(coreName)) return true;
        return false;
    }

    /** Plugins that opened menus since the start first (most first), then by name. */
    static List<Candidate> order(List<Candidate> candidates) {
        List<Candidate> out = new ArrayList<>(candidates);
        out.sort(java.util.Comparator.comparingInt((Candidate c) -> c.opened() > 0 ? 0 : 1)
                .thenComparing(java.util.Comparator.comparingInt(Candidate::opened).reversed())
                .thenComparing(c -> c.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    /** The installed, enabled plugins without Vystorm Core (Core itself, Core plugins and the add-ons left out). */
    List<Candidate> candidates() {
        List<Candidate> out = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin == core || !plugin.isEnabled() || plugin.getName().indexOf('.') >= 0) continue;
            var description = plugin.getDescription();
            if (usesCore(description.getDepend(), description.getSoftDepend(), core.getName())) continue;
            String name = plugin.getName();
            AdapterReg reg = adapters.get(name.toLowerCase(Locale.ROOT));
            String addon = reg != null && reg.addon().isEnabled() ? reg.addon().getName() : null;
            out.add(new Candidate(name, settings.switchedOn(name), addon, memory.screens(name), memory.chests(name)));
        }
        return order(out);
    }

    /** The enabled plugin called {@code name} (case ignored), or null. */
    private static Plugin plugin(String name) {
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) if (plugin.getName().equalsIgnoreCase(name)) return plugin;
        return null;
    }

    /**
     * Writes {@code menu-bridge.plugins.<Plugin>: on} into Core's config.yml (an entry spelt differently is replaced),
     * saves it and applies it at once.
     */
    void setSwitch(String plugin, boolean on) {
        var config = core.getConfig();
        ConfigurationSection section = config.getConfigurationSection("menu-bridge.plugins");
        if (section != null)
            for (String key : section.getKeys(false))
                if (key.equalsIgnoreCase(plugin) && !key.equals(plugin)) section.set(key, null);
        config.set("menu-bridge.plugins." + plugin, on);
        core.saveConfig();
        configure(config);
        core.getLogger().info("Menu bridge: " + plugin + (on ? " switched on: its chest menus open as Vystorm Screens." : " switched off: its chest menus stay chests."));
    }

    private void switchCommand(CommandSender sender, MenuTexts texts, String name, boolean on) {
        Plugin target = plugin(name);
        if (target == null || target.getName().indexOf('.') >= 0) { texts.send(sender, "toggle.unknown", "plugin", name); return; }
        var description = target.getDescription();
        if (target == core || usesCore(description.getDepend(), description.getSoftDepend(), core.getName())) {
            texts.send(sender, "toggle.uses-core", "plugin", target.getName());
            return;
        }
        setSwitch(target.getName(), on);
        texts.send(sender, on ? "toggle.switched-on" : "toggle.switched-off", "plugin", target.getName());
        if (covered(target.getName())) texts.send(sender, "toggle.covered", "plugin", target.getName());
    }

    /** Tab completion of {@code /vadmin menubridge on|off <plugin>}. */
    public static List<String> complete(String[] args) {
        MenuAddonsRuntime runtime = instance;
        if (runtime == null || args.length != 3) return List.of();
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (!sub.equals("on") && !sub.equals("off")) return List.of();
        List<String> out = new ArrayList<>();
        for (Candidate c : runtime.candidates()) if (c.on() != sub.equals("on")) out.add(c.name());
        return out;
    }

    private volatile boolean panelRegistered;

    /** Opens the switch menu; false when Core's panels are not available (the caller shows the text status). */
    boolean openPanel(Player player) {
        try {
            if (!Panels.enabled()) return false;
            Panels panels = Panels.of(core);
            if (!panelRegistered) {
                synchronized (this) {
                    if (!panelRegistered) {
                        panels.register(PANEL, PanelSpec.builder(texts.ref("toggle.title"))
                                .access(p -> p.hasPermission(CORE_ADMIN))
                                .fallback(p -> status(p, texts))
                                .render(this::render).build());
                        panelRegistered = true;
                    }
                }
            }
            PanelOpenResult result = panels.open(player, PANEL);
            return result != null && result != PanelOpenResult.NONE;
        } catch (RuntimeException | LinkageError failure) {
            core.getLogger().warning("Menu bridge switch menu not available: " + failure);
            return false;
        }
    }

    private Panel render(PanelContext ctx) {
        Player p = ctx.player();
        List<Candidate> all = candidates();
        int on = 0;
        Ui.Box list = Ui.col().id("plugins").gap(2).scrollY(230);
        if (all.isEmpty()) list.child(Ui.text(texts.plain(p, "toggle.none")).style(Ui.TextStyle.MUTED));
        for (int i = 0; i < all.size(); i++) {
            Candidate c = all.get(i);
            if (c.on() && c.addon() == null) on++;
            String detail = c.addon() != null ? texts.plain(p, "toggle.addon", "addon", c.addon())
                    : c.opened() > 0 ? texts.plain(p, "toggle.seen", "count", c.opened(), "state", texts.plain(p, c.on() ? "toggle.as-screen" : "toggle.as-chest"))
                    : texts.plain(p, "toggle.unseen");
            Ui.Box row = Ui.row().id("row-" + i).listRow(false).gap(6);
            row.child(Ui.col().gap(1).grow(5).children(Ui.text(c.name()).nowrap(), Ui.text(detail).small().style(Ui.TextStyle.MUTED).nowrap()));
            if (c.addon() != null) row.child(Ui.row().width(60).justify(Ui.Justify.END).child(Ui.badge(texts.plain(p, "toggle.addon-badge")).color("#9aa3b2").solid()));
            else {
                String name = c.name();
                row.child(Ui.row().width(40).justify(Ui.Justify.END).child(Ui.toggle("on-" + i, " ").asSwitch().value(c.on())
                        .onChange((a, value) -> {
                            if (plugin(name) == null) { a.refresh(); return Result.error(texts.plain(a.player(), "toggle.unknown", "plugin", name)); }
                            if (settings.switchedOn(name) != value) setSwitch(name, value);
                            a.refresh();
                            return Result.ok();
                        })));
            }
            list.child(row);
        }
        return Panel.page(texts.plain(p, "toggle.title")).subtitle(texts.plain(p, "toggle.subtitle", "on", on, "all", all.size()))
                .icon(Ui.item(org.bukkit.Material.LEVER)).size(Panel.Size.LARGE)
                .children(Ui.text(texts.plain(p, "toggle.intro")).maxLines(4), Ui.col().card().child(list))
                .footerNote(texts.plain(p, "toggle.footer"));
    }

    /** The chest add-on's own command ({@code /deluxemenusscreens status|reload|forget}). */
    private final class AdapterCommand implements TabExecutor {
        private final Plugin addon;

        AdapterCommand(Plugin addon) { this.addon = addon; }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!sender.hasPermission(ADMIN)) { texts.send(sender, "no-permission"); return true; }
            AdapterReg reg = null;
            for (AdapterReg candidate : adapters.values()) if (candidate.addon() == addon) reg = candidate;
            if (reg == null) { texts.send(sender, "cmd.unavailable", "plugin", addon.getName()); return true; }
            String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "reload" -> { reloadAddon(addon); texts.send(sender, "addon.reloaded", "name", addon.getName()); }
                case "forget" -> texts.send(sender, "forgotten", "count", memory.forget(addon.getLogger()));
                case "status" -> {
                    ChestAdapter adapter = reg.adapter();
                    texts.send(sender, "addon.header", "name", addon.getName());
                    texts.send(sender, "status.plugin", "plugin", adapter.plugin(),
                            "state", texts.plain(sender, reg.settings()[0].enabled(adapter) ? "state.active" : "state.inactive"),
                            "installed", texts.plain(sender, CommandMenuService.installed(adapter.plugin()) ? "state.installed" : "state.missing"),
                            "screens", memory.screens(adapter.plugin()), "chests", memory.chests(adapter.plugin()),
                            "handovers", memory.handOvers(adapter.plugin()));
                    var learned = memory.learned();
                    texts.send(sender, "status.learned", "count", learned.size(), "menus", learned.isEmpty() ? "-" : String.join(", ", learned));
                }
                default -> texts.send(sender, "usage", "label", label);
            }
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
            if (args.length != 1 || !sender.hasPermission(ADMIN)) return List.of();
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
    }
}
