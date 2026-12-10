package Vystorm.vystorm_core._uiMethods.settings;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * What Core writes into a plugin's data folder before the plugin enables. Pure file work, so it is testable without a
 * server.
 *
 * <p>0.85.0: everything is on by default again. A fresh install keeps the jar defaults and its setup counts as done;
 * the setup wizard and {@code /vadmin features} are optional ways to switch things off. A plugin that 0.84.0 installed
 * "inert" (setup still open, every gameplay value still in its off form, no config editor change) is switched on once
 * ({@link Kind#MIGRATED}). A gameplay switch added by a later update is only recorded; the plugin reads the missing key
 * as on. {@code setup.unattended: ask} keeps the 0.84.0 behaviour: fresh installs start with every gameplay switch
 * {@code false} and new switches from updates are written {@code false} once with a notice.
 */
final class GameplayInstall {
    private GameplayInstall() {}

    /** What {@link #prepare} did for one plugin. */
    enum Kind { NOTHING, INERT, UNATTENDED, NEW_SWITCHES, MIGRATED }
    record Result(Kind kind, int count, List<String> paths) {
        static final Result NOTHING = new Result(Kind.NOTHING, 0, List.of());
    }

    /** {@code setup.unattended: ask}: wait for an admin, gameplay features off until then (the 0.84.0 behaviour). @since 0.85.0 */
    static final String ASK = "ask";

    /**
     * The unattended choice: JVM property {@code vystorm.setup} wins over Core's {@code setup.unattended}. Blank means
     * {@code all} (0.85.0: everything on by default); {@code ask} and unknown values mean null (wait for an admin).
     */
    static String unattended(String property, String config) {
        for (String raw : new String[] {property, config}) {
            if (raw == null || raw.isBlank()) continue;
            String value = raw.trim().toLowerCase(Locale.ROOT);
            return List.of(SetupDefinition.ALL, SetupDefinition.RECOMMENDED, SetupDefinition.NONE).contains(value) ? value : null;
        }
        return SetupDefinition.ALL;
    }
    /** Whether a raw unattended value is known (one of the choices, {@code ask} or blank). @since 0.85.0 */
    static boolean knownUnattended(String raw) {
        if (raw == null || raw.isBlank()) return true;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return List.of(SetupDefinition.ALL, SetupDefinition.RECOMMENDED, SetupDefinition.NONE, ASK).contains(value);
    }

    /**
     * Whether the data folder shows an earlier install: {@code config.yml} or any other file outside {@code lang/}
     * (a server that deleted only config.yml to regenerate it keeps its features).
     */
    static boolean existing(Path folder) {
        if (Files.exists(folder.resolve("config.yml"))) return true;
        if (!Files.isDirectory(folder)) return false;
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile)
                    .map(p -> folder.relativize(p).toString().replace('\\', '/'))
                    .anyMatch(name -> !name.startsWith("lang/"));
        } catch (IOException | RuntimeException unreadable) {
            return true; // cannot tell: never treat it as a fresh install
        }
    }

    static String key(SetupDefinition.Target target) { return target.file() + ":" + target.path(); }

    /**
     * Whether every value is still exactly as given in the data folder (the 0.84.0 inert form). A target whose file is
     * neither in the data folder nor in the jar is left out; a missing key or an unreadable file counts as changed.
     * @since 0.85.0
     */
    static boolean unchanged(Path folder, Function<String, String> jarText, Map<SetupDefinition.Target, Object> values) {
        Map<String, YamlConfiguration> files = new LinkedHashMap<>();
        for (var e : values.entrySet()) {
            String name = e.getKey().file();
            YamlConfiguration yaml;
            if (files.containsKey(name)) yaml = files.get(name);
            else {
                Path in = folder.resolve(ConfigEditorService.file(name)).normalize();
                yaml = null;
                if (Files.exists(in)) {
                    yaml = new YamlConfiguration();
                    try { yaml.loadFromString(Files.readString(in)); }
                    catch (IOException | InvalidConfigurationException | RuntimeException broken) { return false; }
                } else if (jarText.apply(name) != null) return false;
                files.put(name, yaml);
            }
            if (yaml == null) continue;
            if (!yaml.contains(e.getKey().path()) || !ConfigHistory.same(yaml.get(e.getKey().path()), e.getValue())) return false;
        }
        return true;
    }

    /**
     * Whether Core's config history ({@code config-history.yml}) holds any saved change of this plugin. An unreadable
     * file counts as yes (never switch on what an admin may have chosen). @since 0.85.0
     */
    static boolean historyMentions(Path historyFile, String plugin) {
        if (historyFile == null || !Files.exists(historyFile)) return false;
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.loadFromString(Files.readString(historyFile)); }
        catch (IOException | InvalidConfigurationException | RuntimeException unreadable) { return true; }
        for (Map<?, ?> entry : yaml.getMapList("entries"))
            if (entry.get("plugin") != null && String.valueOf(entry.get("plugin")).equalsIgnoreCase(plugin)) return true;
        return false;
    }

    /**
     * Writes values into the data files; a missing file starts as the jar's text (comments kept). Values that already
     * match are skipped and a file is only written when something changes. {@code onlyMissing}: keys that exist in the
     * file are left alone.
     *
     * @return the targets written
     */
    static List<SetupDefinition.Target> write(Path folder, Function<String, String> jarText,
                                              Map<SetupDefinition.Target, Object> values, boolean onlyMissing) throws IOException {
        Map<String, List<Map.Entry<SetupDefinition.Target, Object>>> byFile = new LinkedHashMap<>();
        for (var e : values.entrySet()) byFile.computeIfAbsent(e.getKey().file(), f -> new ArrayList<>()).add(e);
        List<SetupDefinition.Target> written = new ArrayList<>();
        for (var entry : byFile.entrySet()) {
            Path out = folder.resolve(ConfigEditorService.file(entry.getKey())).normalize();
            if (!out.startsWith(folder.normalize())) throw new IOException("file outside the data folder: " + entry.getKey());
            String text = Files.exists(out) ? Files.readString(out) : jarText.apply(entry.getKey());
            if (text == null) continue;
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.options().parseComments(true);
            try { yaml.loadFromString(text); }
            catch (InvalidConfigurationException broken) { throw new IOException(entry.getKey() + " is not valid YAML, left as it is", broken); }
            List<SetupDefinition.Target> here = new ArrayList<>();
            for (var change : entry.getValue()) {
                String path = change.getKey().path();
                if (onlyMissing && yaml.contains(path)) continue;
                if (yaml.contains(path) && ConfigHistory.same(yaml.get(path), change.getValue())) continue;
                yaml.set(path, change.getValue());
                here.add(change.getKey());
            }
            if (here.isEmpty()) continue;
            Files.createDirectories(out.getParent());
            AtomicFiles.write(out, yaml);
            written.addAll(here);
        }
        return written;
    }

    /** {@link #prepare(String, Path, Function, SetupDefinition, SetupState, String, Function, Predicate, String)} without config history (tests). */
    static Result prepare(String plugin, Path folder, Function<String, String> jarText, SetupDefinition definition,
                          SetupState state, String unattended, Function<SetupDefinition.Target, Object> defaults) throws IOException {
        return prepare(plugin, folder, jarText, definition, state, unattended, defaults, p -> false, "test");
    }

    /**
     * The decision for one plugin with a {@code setup.yml}, made in Core's enable before the plugin enables.
     *
     * @param definition   the parsed setup, null if it is broken (then only the status is observed)
     * @param unattended   {@code all} / {@code recommended} / {@code none} / a preset, or null ({@code ask})
     * @param defaults     jar default of a target
     * @param adminChanged whether Core's config history holds a change of this plugin
     * @param version      Core's version, recorded with the one-time 0.85.0 migration
     */
    static Result prepare(String plugin, Path folder, Function<String, String> jarText, SetupDefinition definition,
                          SetupState state, String unattended, Function<SetupDefinition.Target, Object> defaults,
                          Predicate<String> adminChanged, String version) throws IOException {
        boolean existing = existing(folder);
        SetupState.Status before = state.status(plugin);
        state.observe(plugin, existing);
        if (state.damaged() || definition == null) return Result.NOTHING;
        SetupDefinition.Gameplay gameplay = definition.gameplay();
        boolean fresh = before == null && !existing;
        if (!gameplay.declared()) {
            // questions only: on a fresh install the jar defaults already apply, so nothing is left open (no join hint)
            if (fresh && unattended != null) state.mark(plugin, SetupState.Status.DONE);
            else if (unattended != null && state.pending(plugin) && state.migrated(plugin) == null) {
                // 0.85.0, once: an open question-only setup from an earlier start stops sending join hints (the jar
                // defaults apply; /vadmin setup still offers it)
                state.migrated(plugin, version);
                state.mark(plugin, SetupState.Status.DONE);
            }
            return Result.NOTHING;
        }
        List<String> declared = gameplay.switches().stream().map(GameplayInstall::key).toList();
        if (state.pending(plugin) && unattended != null) {
            if (fresh) {
                Map<SetupDefinition.Target, Object> values = definition.choice(unattended, defaults);
                List<SetupDefinition.Target> written = write(folder, jarText, values == null ? Map.of() : values, false);
                state.mark(plugin, SetupState.Status.DONE);
                state.known(plugin, declared);
                return new Result(Kind.UNATTENDED, written.size(), written.stream().map(GameplayInstall::key).toList());
            }
            if (state.migrated(plugin) == null) {
                // 0.85.0, once per plugin: an install that 0.84.0 left switched off and nobody touched gets its features
                state.migrated(plugin, version);
                if (unchanged(folder, jarText, gameplay.inertValues()) && !adminChanged.test(plugin)) {
                    Map<SetupDefinition.Target, Object> values = definition.choice(unattended, defaults);
                    List<SetupDefinition.Target> written = write(folder, jarText, values == null ? Map.of() : values, false);
                    state.mark(plugin, SetupState.Status.DONE);
                    Set<String> all = new LinkedHashSet<>(declared);
                    Set<String> known = state.known(plugin);
                    if (known != null) all.addAll(known);
                    state.known(plugin, all);
                    return new Result(Kind.MIGRATED, written.size(), written.stream().map(GameplayInstall::key).toList());
                }
            }
        }
        Set<String> known = state.known(plugin);
        if (fresh) { // setup.unattended: ask (the 0.84.0 behaviour)
            write(folder, jarText, gameplay.inertValues(), false);
            state.known(plugin, declared);
            return new Result(Kind.INERT, declared.size(), declared);
        }
        if (known == null) { // first sight of the gameplay section on an existing install: only remember it
            state.known(plugin, declared);
            return Result.NOTHING;
        }
        Set<String> all = new LinkedHashSet<>(known);
        all.addAll(declared);
        if (unattended != null) {
            // 0.85.0: a switch added by an update is only recorded; the plugin reads the missing key as on
            if (!all.equals(known)) state.known(plugin, all);
            return Result.NOTHING;
        }
        Map<SetupDefinition.Target, Object> added = new LinkedHashMap<>();
        for (SetupDefinition.Target t : gameplay.switches()) if (!known.contains(key(t))) added.put(t, Boolean.FALSE);
        if (added.isEmpty()) return Result.NOTHING;
        List<String> written = write(folder, jarText, added, true).stream().map(GameplayInstall::key).toList();
        state.known(plugin, all);
        if (written.isEmpty()) return Result.NOTHING;
        Set<String> notice = new LinkedHashSet<>(state.notice(plugin));
        notice.addAll(written);
        state.notice(plugin, notice);
        return new Result(Kind.NEW_SWITCHES, written.size(), written);
    }
}
