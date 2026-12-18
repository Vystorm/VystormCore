package Vystorm.vystorm_core._uiMethods.settings;

import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.main;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

/**
 * First-run setups from each plugin's {@code setup.yml}: join hint, question dialogs, preview, confirmed write. @since 0.54.0
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class FirstRunSetup implements Listener {
    private static final int PREVIEW_LINES = 8, VALUE = 40;
    private static SetupState state;
    private static Plugin core;
    private static final Map<String, SetupDefinition> definitions = new HashMap<>();
    /** setup.yml warnings already logged: definitions are parsed again on the first tick, the warning stays one line. */
    private static final java.util.Set<String> warned = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static void warnOnce(Plugin plugin, String message) {
        if (warned.add(plugin.getName().toLowerCase(java.util.Locale.ROOT) + "|" + message)) plugin.getLogger().warning(message);
    }

    private FirstRunSetup() {}
    private static Lang lang() { return Localization.get().core(); }

    /** Call first in Core's enable: dependents have not written their configs yet, so new installs can be told apart. */
    public static void snapshot(Plugin corePlugin) {
        core = corePlugin;
        state = new SetupState(corePlugin.getDataFolder().toPath().resolve("setup-state.yml"));
        String unattended = null;
        try {
            String property = System.getProperty("vystorm.setup"), configured = corePlugin.getConfig().getString("setup.unattended", "");
            unattended = GameplayInstall.unattended(property, configured);
            String raw = property != null && !property.isBlank() ? property : configured;
            if (!GameplayInstall.knownUnattended(raw))
                corePlugin.getLogger().warning("setup.unattended '" + raw + "' is unknown: use all, recommended, none or ask. Until then new plugins wait for an admin with their gameplay features off.");
        } catch (RuntimeException failure) { corePlugin.getLogger().warning("setup.unattended not read: " + failure); }
        java.nio.file.Path history = corePlugin.getDataFolder().toPath().resolve("config-history.yml");
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            try (InputStream in = plugin.getResource(SetupDefinition.FILE)) {
                if (in == null) continue;
                SetupDefinition d = definition(plugin);
                var result = GameplayInstall.prepare(plugin.getName(), plugin.getDataFolder().toPath(), file -> jarText(plugin, file), d, state, unattended, defaults(plugin),
                        name -> GameplayInstall.historyMentions(history, name), Vystorm.vystorm_core.CoreApi.VERSION);
                String shown = d == null ? SetupDefinition.prettyName(plugin.getName()) : d.displayName(plugin.getName(), "en");
                switch (result.kind()) {
                    case INERT -> corePlugin.getLogger().info(shown + " installed with " + result.count()
                            + " gameplay features off (setup.unattended: ask). Switch them on with /vadmin setup " + plugin.getName());
                    case UNATTENDED -> {
                        if (!SetupDefinition.ALL.equals(unattended)) corePlugin.getLogger().info(shown + " set up unattended (" + unattended + "), "
                                + result.count() + " settings written");
                    }
                    case MIGRATED -> corePlugin.getLogger().info(shown + ": gameplay features switched on (Vystorm Core 0.84.0 had installed them off and nobody changed them). "
                            + "To switch something off: /vadmin features " + plugin.getName());
                    default -> {}
                }
            } catch (IOException | RuntimeException failure) { corePlugin.getLogger().warning("Setup state of " + plugin.getName() + ": " + failure); }
        }
    }
    private static String jarText(Plugin plugin, String file) {
        try (InputStream in = plugin.getResource(file)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) { return null; }
    }
    /** The jar default of a setup target, each default file read once per call site. */
    static java.util.function.Function<SetupDefinition.Target, Object> defaults(Plugin plugin) {
        Map<String, java.util.Optional<YamlConfiguration>> files = new HashMap<>();
        return target -> {
            YamlConfiguration yaml = files.computeIfAbsent(target.file(), f -> java.util.Optional.ofNullable(ConfigEditorService.defaults(plugin, f))).orElse(null);
            return yaml == null || yaml.isConfigurationSection(target.path()) ? null : yaml.get(target.path());
        };
    }
    public static void start(Plugin corePlugin) {
        Bukkit.getPluginManager().registerEvents(new FirstRunSetup(), corePlugin);
        // First tick: every plugin is enabled, so broken setup.yml files are reported once at startup.
        Vystorm.vystorm_core.schedule.TaskGroup.of(corePlugin, "setup").now(() -> {
            // snapshot() parsed setup.yml before the plugins enabled; plugins that adapt it at runtime (Rails/Paddock
            // without an economy) answer differently now, so read it again from the enabled plugin
            definitions.clear();
            List<String> open = new ArrayList<>();
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) if (plugin.isEnabled() && definition(plugin) != null && pending(plugin.getName())) open.add(name(plugin, null));
            if (!open.isEmpty()) corePlugin.getLogger().info("Optional setup not done yet (an admin can run it in game with /vadmin setup): " + String.join(", ", open));
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
                List<String> fresh = state == null ? List.of() : state.notice(plugin.getName());
                if (plugin.isEnabled() && !fresh.isEmpty()) corePlugin.getLogger().info(name(plugin, null) + ": " + fresh.size()
                        + " new gameplay feature(s) from the update are off (setup.unattended: ask). Switch them on with /vadmin features " + plugin.getName() + ": " + String.join(", ", fresh));
            }
        });
    }

    private static Plugin plugin(String name) {
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) if (p.getName().equalsIgnoreCase(name) && p.isEnabled()) return p;
        return null;
    }
    private static SetupDefinition definition(Plugin plugin) {
        String key = plugin.getName().toLowerCase(java.util.Locale.ROOT);
        if (definitions.containsKey(key)) return definitions.get(key);
        SetupDefinition parsed = null;
        try (InputStream in = plugin.getResource(SetupDefinition.FILE)) {
            // a single invalid question (one world in a world question, a renamed key) costs that question only,
            // never the gameplay section: one warning naming it, once per server start
            if (in != null) parsed = SetupDefinition.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), defaults(plugin), ConfigEditorService::secret,
                    dropped -> warnOnce(plugin, "setup.yml: " + dropped));
        } catch (IOException | SetupDefinition.Invalid | RuntimeException failure) {
            warnOnce(plugin, "setup.yml ignored: " + failure.getMessage());
        }
        definitions.put(key, parsed);
        return parsed;
    }
    /** The name the setup texts show: setup.yml {@code title} or the plugin.yml name made readable (0.84.0). */
    static String name(Plugin plugin, org.bukkit.command.CommandSender viewer) {
        SetupDefinition d = definition(plugin);
        String language = viewer == null ? "en" : Localization.get().language(viewer);
        return d == null ? SetupDefinition.prettyName(plugin.getName()) : d.displayName(plugin.getName(), language);
    }
    static boolean has(String name) { Plugin p = plugin(name); return p != null && definition(p) != null; }
    static boolean pending(String name) { return state != null && state.pending(name) && has(name); }
    private static List<Plugin> available(Player p, boolean onlyPending) {
        List<Plugin> out = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins())
            if (plugin.isEnabled() && p.hasPermission(ConfigEditor.permission(plugin)) && definition(plugin) != null && (!onlyPending || pending(plugin.getName()))) out.add(plugin);
        out.sort(java.util.Comparator.comparing(Plugin::getName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }
    static boolean anyPending(Player p) { return setupOn() && !available(p, true).isEmpty(); }

    /** setup.enabled (0.65.0): off = no join hint, no setup list, no setup button. */
    static boolean setupOn() { return Vystorm.vystorm_core.lifecycle.CoreSwitches.on(Vystorm.vystorm_core.lifecycle.CoreSwitches.Switch.SETUP); }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (!setupOn()) return;
        Player p = event.getPlayer();
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "setup").entityLater(p, 60L, () -> {
            if (!p.isOnline()) return;
            for (Plugin plugin : available(p, false)) {
                List<String> fresh = state.notice(plugin.getName());
                if (fresh.isEmpty()) continue;
                Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(p, lang().component(p, "setup-flow.new-features", "plugin", plugin.getName(), "name", name(plugin, p), "count", fresh.size())
                        .clickEvent(ClickEvent.runCommand("/vadmin features " + plugin.getName()))
                        .hoverEvent(Component.text(String.join("\n", fresh))));
                try { state.notice(plugin.getName(), List.of()); }
                catch (IOException failure) { core.getLogger().warning("Setup notice: " + failure); }
            }
            List<Plugin> open = available(p, true).stream().filter(target -> state.promptDue(target.getName(), System.currentTimeMillis())).toList();
            if (open.isEmpty()) return;
            boolean one = open.size() == 1;
            Component line = one ? lang().component(p, "setup-flow.hint-one", "plugin", open.getFirst().getName(), "name", name(open.getFirst(), p)) : lang().component(p, "setup-flow.hint-many", "count", open.size());
            Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(p, line.clickEvent(ClickEvent.runCommand("/vadmin setup" + (one ? " " + open.getFirst().getName() : "")))
                    .hoverEvent(lang().component(p, "setup-flow.hint-hover")));
        });
    }

    /** {@code name == null}: the list of setups this admin may run. */
    public static void open(Player p, String name) {
        if (!setupOn()) { lang().send(p, "feature-off"); return; }
        if (name != null) {
            Plugin plugin = plugin(name);
            if (plugin == null || !p.hasPermission(ConfigEditor.permission(plugin)) || definition(plugin) == null) { lang().send(p, "setup-flow.unknown", "plugin", name, "name", name); return; }
            p.closeInventory();
            intro(p, plugin);
            return;
        }
        List<Plugin> list = available(p, false);
        if (list.isEmpty()) { lang().send(p, "setup-flow.none"); return; }
        p.closeInventory();
        List<DialogButton> buttons = new ArrayList<>();
        for (Plugin plugin : list) buttons.add(new DialogButton(lang().component(p, pending(plugin.getName()) ? "setup-flow.list-open" : "setup-flow.list-done", "plugin", plugin.getName(), "name", name(plugin, p)), (v, r) -> intro(v, plugin)));
        show(p, null, lang().component(p, "setup-flow.list-title"), List.of(lang().component(p, "setup-flow.list-text")), List.of(), buttons, 2);
    }
    private static boolean valid(Player v, Plugin plugin) { return v.isOnline() && (plugin == null || (plugin.isEnabled() && v.hasPermission(ConfigEditor.permission(plugin)))); }
    private static void show(Player p, Plugin plugin, Component title, List<Component> body, List<DialogInput> inputs, List<DialogButton> buttons, int columns) {
        main.getApi().dialogs().open(core, p, new DialogRequest(title, body.stream().map(c -> (DialogBody) DialogBody.plainMessage(c, 300)).toList(), inputs, buttons,
                v -> valid(v, plugin), () -> {}, lang().text(p, "common.close"), columns));
    }
    private static String language(Player p) { return Localization.get().language(p); }

    private static void intro(Player p, Plugin plugin) {
        SetupDefinition d = definition(plugin);
        if (d == null) return;
        SetupDefinition.Gameplay gameplay = d.gameplay();
        List<DialogButton> buttons = new ArrayList<>();
        if (gameplay.declared()) {
            String language = language(p);
            buttons.add(new DialogButton(lang().component(p, "setup-flow.features-all"), (v, r) -> features(v, plugin, d, gameplay.groupsOf(SetupDefinition.ALL))));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.recommended"), (v, r) -> {
                java.util.Set<String> on = gameplay.groupsOf(SetupDefinition.RECOMMENDED);
                SetupDefinition asked = d.forFeatures(on);
                preview(v, plugin, asked, gameplay.values(on, defaults(plugin)), recommended(asked), 0);
            }));
            for (var preset : gameplay.presets())
                buttons.add(new DialogButton(Component.text(SetupDefinition.text(preset.label(), language)), (v, r) -> features(v, plugin, d, gameplay.groupsOf(preset.id()))));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.features-choose"), (v, r) -> choose(v, plugin, d, current(plugin, gameplay))));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.features-none"), (v, r) -> features(v, plugin, d, java.util.Set.of())));
        } else {
            buttons.add(new DialogButton(lang().component(p, "setup-flow.recommended"), (v, r) -> {
                // 0.88.3: Core's server name has no recommendation, so "Recommended" asks it before the preview
                List<SetupDefinition.Question> first = askedAnyway(plugin, d);
                if (first.isEmpty()) preview(v, plugin, d, Map.of(), recommended(d), 0);
                else question(v, plugin, new SetupDefinition(d.intro(), first, d.gameplay(), d.title()), 0, new LinkedHashMap<>(), false, d.changes(recommended(d)));
            }));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.questions"), (v, r) -> question(v, plugin, d, 0, new LinkedHashMap<>(), false, Map.of())));
        }
        buttons.addAll(Arrays.asList(
                new DialogButton(lang().component(p, "setup-flow.later"), (v, r) -> {
                    try { state.snooze(plugin.getName(), System.currentTimeMillis() + java.time.Duration.ofDays(1).toMillis()); }
                    catch (IOException failure) { core.getLogger().warning("Setup snooze: " + failure); }
                    lang().send(v, "setup-flow.later-note", "plugin", plugin.getName(), "name", name(plugin, v));
                }),
                // with a gameplay section "Skip" leaves the features as they are now (on by default since 0.85.0)
                new DialogButton(lang().component(p, "setup-flow.skip"), (v, r) -> finish(v, plugin, SetupState.Status.SKIPPED,
                        gameplay.declared() ? "setup-flow.skipped-inert" : "setup-flow.skipped"))));
        List<Component> body = new ArrayList<>();
        if (!d.intro().isEmpty()) body.add(Component.text(SetupDefinition.text(d.intro(), language(p))));
        if (gameplay.declared()) body.add(lang().component(p, "setup-flow.features-text", "plugin", plugin.getName(), "name", name(plugin, p)));
        body.add(lang().component(p, "setup-flow.intro-note"));
        show(p, plugin, lang().component(p, "setup-flow.intro-title", "plugin", plugin.getName(), "name", name(plugin, p)), body, List.of(), buttons, 2);
    }

    /** The gameplay groups that are on now: a switch of the group is true, or an inert value differs from its inert form. */
    static java.util.Set<String> current(Plugin plugin, SetupDefinition.Gameplay gameplay) {
        java.util.Set<String> on = new java.util.LinkedHashSet<>();
        for (var group : gameplay.groups()) {
            boolean enabled = group.switches().stream().anyMatch(t -> Boolean.TRUE.equals(ConfigEditor.service().value(plugin, t.file(), t.path())));
            if (!enabled) enabled = group.inert().entrySet().stream().anyMatch(e -> {
                Object now = ConfigEditor.service().value(plugin, e.getKey().file(), e.getKey().path());
                return now != null && !ConfigHistory.same(now, e.getValue());
            });
            if (enabled) on.add(group.id());
        }
        return on;
    }

    /**
     * After the Features step: the questions (they can still refine values), then the preview. Questions the Features
     * choice already answered are left out ({@link SetupDefinition#questionsFor}, 0.84.0).
     */
    private static void features(Player p, Plugin plugin, SetupDefinition all, java.util.Set<String> on) {
        SetupDefinition d = all.forFeatures(on);
        Map<SetupDefinition.Target, Object> base = d.gameplay().values(on, defaults(plugin));
        if (d.questions().isEmpty()) preview(p, plugin, d, base, Map.of(), 0);
        else question(p, plugin, d, 0, new LinkedHashMap<>(), false, base);
    }

    /** One toggle per gameplay group, with its description as tooltip. */
    private static void choose(Player p, Plugin plugin, SetupDefinition d, java.util.Set<String> on) {
        String language = language(p);
        List<DialogButton> buttons = new ArrayList<>();
        for (var group : d.gameplay().groups()) {
            Component label = Component.text((on.contains(group.id()) ? "☑ " : "☐ ") + SetupDefinition.text(group.label(), language));
            Component tooltip = group.description().isEmpty() ? null : Component.text(SetupDefinition.text(group.description(), language));
            buttons.add(new DialogButton(label, tooltip, (v, r) -> {
                java.util.Set<String> next = new java.util.LinkedHashSet<>(on);
                if (!next.remove(group.id())) next.add(group.id());
                choose(v, plugin, d, next);
            }));
        }
        buttons.add(new DialogButton(lang().component(p, "setup-flow.next"), (v, r) -> features(v, plugin, d, on)));
        buttons.add(new DialogButton(lang().component(p, "setup-flow.back"), (v, r) -> intro(v, plugin)));
        List<Component> body = new ArrayList<>(List.of(lang().component(p, "setup-flow.features-pick")));
        // 0.84.0: the line about new chunks only for plugins with a group marked world: true
        if (d.gameplay().changesWorld()) body.add(lang().component(p, "setup-flow.features-world"));
        show(p, plugin, lang().component(p, "setup-flow.features-title", "plugin", plugin.getName(), "name", name(plugin, p)), body, List.of(), buttons, 1);
    }

    /** Core's setup question for {@code branding.name} (0.88.3). */
    static final String SERVER_NAME = "server-name";
    /** Questions the "Recommended" path still asks: Core's server name, nothing for other plugins. @since 0.88.3 */
    private static List<SetupDefinition.Question> askedAnyway(Plugin plugin, SetupDefinition d) {
        return askedAnyway(core != null && plugin.getName().equals(core.getName()), d);
    }
    static List<SetupDefinition.Question> askedAnyway(boolean coreSetup, SetupDefinition d) {
        if (!coreSetup) return List.of();
        return d.questions().stream().filter(q -> SERVER_NAME.equals(q.id())).toList();
    }

    private static Map<String, String> recommended(SetupDefinition d) {
        Map<String, String> answers = new LinkedHashMap<>();
        for (var q : d.questions()) if (q.recommended() != null) answers.put(q.id(), q.recommended());
        return answers;
    }

    private static void question(Player p, Plugin plugin, SetupDefinition d, int index, Map<String, String> answers, boolean editing,
                                 Map<SetupDefinition.Target, Object> base) {
        if (index >= d.questions().size()) { preview(p, plugin, d, base, answers, 0); return; }
        SetupDefinition.Question q = d.questions().get(index);
        String language = language(p);
        Component title = lang().component(p, "setup-flow.question-title", "plugin", plugin.getName(), "name", name(plugin, p), "index", index + 1, "total", d.questions().size());
        List<Component> body = List.of(Component.text(SetupDefinition.text(q.text(), language)));
        List<DialogButton> buttons = new ArrayList<>();
        List<DialogInput> inputs = new ArrayList<>();
        if (q.type() == SetupDefinition.Type.CHOICE) {
            for (var option : q.options()) {
                Component label = Component.text(SetupDefinition.text(option.label(), language));
                if (option.id().equals(answers.get(q.id()))) label = label.append(Component.text(" ✓"));
                if (option.id().equals(q.recommended())) label = label.append(Component.text(" ★"));
                buttons.add(new DialogButton(label, (v, r) -> { answers.put(q.id(), option.id()); question(v, plugin, d, editing ? d.questions().size() : index + 1, answers, editing, base); }));
            }
        } else {
            Object current = ConfigEditor.service().value(plugin, q.target().file(), q.target().path());
            String shown = current instanceof Number n ? ConfigEditorService.plainNumber(n.doubleValue()) : current == null ? "" : String.valueOf(current);
            boolean typedText = q.type() == SetupDefinition.Type.TEXT;
            int limit = typedText ? q.maxLength() : SetupDefinition.TEXT_LIMIT;
            String initial = answers.getOrDefault(q.id(), shown);
            if (initial.length() > limit) initial = initial.substring(0, limit);
            inputs.add(DialogInput.text("value", Component.text(SetupDefinition.text(q.text(), language))).initial(initial).maxLength(limit).build());
            buttons.add(new DialogButton(lang().component(p, "setup-flow.next"), (v, r) -> {
                String text = r.getText("value");
                if (q.type() == SetupDefinition.Type.NUMBER && q.number(text) == null) { lang().send(v, "setup-flow.invalid"); question(v, plugin, d, index, answers, editing, base); return; }
                if (typedText) {
                    // 0.88.3: one trimmed line within the question's max; an empty field keeps the current value
                    String line = q.typed(text);
                    if (line == null) { lang().send(v, "setup-flow.too-long", "max", q.maxLength()); question(v, plugin, d, index, answers, editing, base); return; }
                    if (line.isEmpty()) answers.remove(q.id()); else answers.put(q.id(), line);
                    question(v, plugin, d, editing ? d.questions().size() : index + 1, answers, editing, base);
                    return;
                }
                answers.put(q.id(), text);
                question(v, plugin, d, editing ? d.questions().size() : index + 1, answers, editing, base);
            }));
        }
        buttons.add(new DialogButton(lang().component(p, "setup-flow.keep"), (v, r) -> { answers.remove(q.id()); question(v, plugin, d, editing ? d.questions().size() : index + 1, answers, editing, base); }));
        show(p, plugin, title, body, inputs, buttons, 2);
    }

    static void preview(Player p, Plugin plugin, SetupDefinition d, Map<SetupDefinition.Target, Object> base, Map<String, String> answers, int page) {
        Map<SetupDefinition.Target, Object> changes = new LinkedHashMap<>(base);
        changes.putAll(d.changes(answers));
        List<DialogButton> details = new ArrayList<>();
        Map<SetupDefinition.Target, Object> effective = new LinkedHashMap<>();
        List<Component> body = new ArrayList<>();
        for (var e : changes.entrySet()) {
            Object before = ConfigEditor.service().value(plugin, e.getKey().file(), e.getKey().path());
            if (ConfigHistory.same(before, e.getValue())) continue;
            effective.put(e.getKey(), e.getValue());
            int index = effective.size() - 1;
            if (index / PREVIEW_LINES != page) continue;
            var target = e.getKey();
            String path = target.file() + " · " + target.path();
            Component line = lang().component(p, "setup-flow.preview-line", "target", path, "before", ConfigHistory.show(before, VALUE), "after", ConfigHistory.show(e.getValue(), VALUE));
            details.add(new DialogButton(line, (v, r) -> show(v, plugin, Component.text(path),
                    List.of(Component.text(Objects.toString(before, "—")), Component.text("→"), Component.text(Objects.toString(e.getValue(), "—"))),
                    List.of(), List.of(new DialogButton(lang().component(v, "setup-flow.back"), (viewer, response) -> preview(viewer, plugin, d, base, answers, page))), 1)));
        }
        List<DialogButton> buttons = new ArrayList<>(details);
        if (page > 0) buttons.add(new DialogButton(lang().component(p, "common.previous"), (v, r) -> preview(v, plugin, d, base, answers, page - 1)));
        if ((page + 1) * PREVIEW_LINES < effective.size()) buttons.add(new DialogButton(lang().component(p, "common.next"), (v, r) -> preview(v, plugin, d, base, answers, page + 1)));
        if (effective.isEmpty()) {
            body.add(lang().component(p, "setup-flow.unchanged"));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.finish"), (v, r) -> finish(v, plugin, SetupState.Status.DONE, "setup-flow.done")));
        } else {
            body.addFirst(lang().component(p, "setup-flow.preview-text"));
            buttons.add(new DialogButton(lang().component(p, "setup-flow.apply"), (v, r) -> {
                if (ConfigEditor.service().applyBatch(v, plugin.getName(), effective)) finish(v, plugin, SetupState.Status.DONE, "setup-flow.done");
            }));
        }
        buttons.add(new DialogButton(lang().component(p, "setup-flow.back"), (v, r) -> {
            List<DialogButton> choices = new ArrayList<>();
            if (d.gameplay().declared()) choices.add(new DialogButton(lang().component(v, "setup-flow.features"), (viewer, response) -> intro(viewer, plugin)));
            for (int i = 0; i < d.questions().size(); i++) {
                int index = i;
                choices.add(new DialogButton(Component.text(SetupDefinition.text(d.questions().get(i).text(), language(v))),
                        (viewer, response) -> question(viewer, plugin, d, index, answers, true, base)));
            }
            show(v, plugin, lang().component(v, "setup-flow.questions"), List.of(), List.of(), choices, 1);
        }));
        show(p, plugin, lang().component(p, "setup-flow.preview-title", "plugin", plugin.getName(), "name", name(plugin, p)), body, List.of(), buttons, 2);
    }

    /** Setups the sender may run from the console: one plugin by name, or {@code *} for every plugin with a setup. */
    static List<Plugin> targets(org.bukkit.command.CommandSender sender, String name) {
        List<Plugin> out = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins())
            if (plugin.isEnabled() && sender.hasPermission(ConfigEditor.permission(plugin)) && definition(plugin) != null
                    && ("*".equals(name) || plugin.getName().equalsIgnoreCase(name))) out.add(plugin);
        out.sort(java.util.Comparator.comparing(Plugin::getName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Choices for tab completion: the built-in ones plus the presets of the named plugin (or of all for {@code *}). */
    public static List<String> choices(org.bukkit.command.CommandSender sender, String name) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(List.of(SetupDefinition.ALL, SetupDefinition.RECOMMENDED, SetupDefinition.NONE));
        for (Plugin plugin : targets(sender, name)) for (var preset : definition(plugin).gameplay().presets()) out.add(preset.id());
        return List.copyOf(out);
    }
    /** Plugins for tab completion: open setups first, then {@code *} and the rest. */
    public static List<String> setupPlugins(org.bukkit.command.CommandSender sender) {
        List<String> out = new ArrayList<>();
        List<Plugin> all = targets(sender, "*");
        all.stream().filter(p -> pending(p.getName())).forEach(p -> out.add(p.getName()));
        out.add("*");
        all.stream().filter(p -> !pending(p.getName())).forEach(p -> out.add(p.getName()));
        return out;
    }

    /**
     * {@code /vadmin setup <plugin|*> <all|recommended|none|preset>}, also from the console: applies the choice through the
     * config editor (history actor = sender), marks the setup done. A plugin whose file is not registered with the config
     * editor gets the values written into the file directly; it applies after a restart. @since 0.84.0
     */
    public static void console(org.bukkit.command.CommandSender sender, String name, String choice) {
        List<Plugin> plugins = targets(sender, name);
        if (plugins.isEmpty()) { lang().send(sender, "*".equals(name) ? "setup-flow.none" : "setup-flow.unknown", "plugin", name, "name", name); return; }
        for (Plugin plugin : plugins) {
            SetupDefinition d = definition(plugin);
            var values = d.choice(choice, defaults(plugin));
            if (values == null) {
                lang().send(sender, "setup-flow.console-unknown", "plugin", plugin.getName(), "name", name(plugin, sender), "choice", choice,
                        "choices", String.join(", ", choices(sender, plugin.getName())));
                continue;
            }
            Map<SetupDefinition.Target, Object> registered = new LinkedHashMap<>(), unregistered = new LinkedHashMap<>();
            for (var e : values.entrySet()) {
                Object now = ConfigEditor.service().value(plugin, e.getKey().file(), e.getKey().path());
                if (now == null) unregistered.put(e.getKey(), e.getValue());
                else if (!ConfigHistory.same(now, e.getValue())) registered.put(e.getKey(), e.getValue());
            }
            if (!registered.isEmpty() && !ConfigEditor.service().applyBatch(sender, plugin.getName(), registered)) continue;
            int direct;
            try { direct = GameplayInstall.write(plugin.getDataFolder().toPath(), file -> jarText(plugin, file), unregistered, false).size(); }
            catch (IOException | RuntimeException failure) {
                lang().send(sender, "config.not-saved", "plugin", plugin.getName(), "name", name(plugin, sender), "file", "", "reason", String.valueOf(failure.getMessage()));
                continue;
            }
            mark(plugin, SetupState.Status.DONE);
            lang().send(sender, direct > 0 ? "setup-flow.console-restart" : "setup-flow.console-done", "plugin", plugin.getName(), "name", name(plugin, sender),
                    "choice", choice.toLowerCase(java.util.Locale.ROOT), "count", registered.size() + direct);
        }
    }

    /** {@code api.settings().setupHint}: the clickable "not set up yet" line for admins, null otherwise. */
    static Component hint(org.bukkit.command.CommandSender viewer, Plugin plugin) {
        if (viewer == null || plugin == null || !setupOn() || !pending(plugin.getName()) || !viewer.hasPermission(ConfigEditor.permission(plugin))) return null;
        return lang().component(viewer, "setup-flow.admin-hint", "plugin", plugin.getName(), "name", name(plugin, viewer))
                .clickEvent(ClickEvent.runCommand("/vadmin setup " + plugin.getName()));
    }

    private static void finish(Player p, Plugin plugin, SetupState.Status status, String message) {
        mark(plugin, status);
        lang().send(p, message, "plugin", plugin.getName(), "name", name(plugin, p));
    }
    private static void mark(Plugin plugin, SetupState.Status status) {
        try { if (state != null) state.mark(plugin.getName(), status); }
        catch (IOException | RuntimeException failure) { if (core != null) core.getLogger().warning("Setup state of " + plugin.getName() + " not saved: " + failure); }
    }
    /** Tests: a state file without Core's enable. */
    static void useState(SetupState testState) { state = testState; }
}
