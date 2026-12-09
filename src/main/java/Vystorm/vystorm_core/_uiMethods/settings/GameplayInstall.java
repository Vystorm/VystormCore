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
import java.util.stream.Stream;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * "Installed inert" (0.84.0): what Core writes into a plugin's data folder before the plugin enables. Pure file work,
 * so it is testable without a server. A fresh install gets the jar's config with every gameplay switch {@code false};
 * an existing install is never rewritten, except that a gameplay switch added by a later update is written
 * {@code false} once when the file lacks it (the plugin would read the missing key as "on").
 */
final class GameplayInstall {
    private GameplayInstall() {}

    /** What {@link #prepare} did for one plugin. */
    enum Kind { NOTHING, INERT, UNATTENDED, NEW_SWITCHES }
    record Result(Kind kind, int count, List<String> paths) {
        static final Result NOTHING = new Result(Kind.NOTHING, 0, List.of());
    }

    /** The unattended choice: JVM property {@code vystorm.setup} wins over Core's {@code setup.unattended}; blank/unknown = none. */
    static String unattended(String property, String config) {
        for (String raw : new String[] {property, config}) {
            if (raw == null || raw.isBlank()) continue;
            String value = raw.trim().toLowerCase(Locale.ROOT);
            return List.of(SetupDefinition.ALL, SetupDefinition.RECOMMENDED, SetupDefinition.NONE).contains(value) ? value : null;
        }
        return null;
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

    /**
     * The decision for one plugin with a {@code setup.yml}, made in Core's enable before the plugin enables.
     *
     * @param definition the parsed setup, null if it is broken (then only the status is observed)
     * @param unattended {@code all} / {@code recommended} / {@code none}, or null
     * @param defaults   jar default of a target
     */
    static Result prepare(String plugin, Path folder, Function<String, String> jarText, SetupDefinition definition,
                          SetupState state, String unattended, Function<SetupDefinition.Target, Object> defaults) throws IOException {
        boolean existing = existing(folder);
        SetupState.Status before = state.status(plugin);
        state.observe(plugin, existing);
        if (state.damaged() || definition == null) return Result.NOTHING;
        SetupDefinition.Gameplay gameplay = definition.gameplay();
        // only plugins that declare gameplay are set up unattended; the others keep their open questions (no effect on play)
        if (!gameplay.declared()) return Result.NOTHING;
        List<String> declared = gameplay.switches().stream().map(GameplayInstall::key).toList();
        if (state.pending(plugin) && unattended != null) {
            Map<SetupDefinition.Target, Object> values = definition.choice(unattended, defaults);
            List<SetupDefinition.Target> written = write(folder, jarText, values == null ? Map.of() : values, false);
            state.mark(plugin, SetupState.Status.DONE);
            state.known(plugin, declared);
            return new Result(Kind.UNATTENDED, written.size(), written.stream().map(GameplayInstall::key).toList());
        }
        Set<String> known = state.known(plugin);
        if (before == null && !existing) {
            write(folder, jarText, gameplay.inertValues(), false);
            state.known(plugin, declared);
            return new Result(Kind.INERT, declared.size(), declared);
        }
        if (known == null) { // first sight of the gameplay section on an existing install: only remember it
            state.known(plugin, declared);
            return Result.NOTHING;
        }
        Map<SetupDefinition.Target, Object> fresh = new LinkedHashMap<>();
        for (SetupDefinition.Target t : gameplay.switches()) if (!known.contains(key(t))) fresh.put(t, Boolean.FALSE);
        if (fresh.isEmpty()) return Result.NOTHING;
        List<String> written = write(folder, jarText, fresh, true).stream().map(GameplayInstall::key).toList();
        Set<String> all = new LinkedHashSet<>(known);
        all.addAll(declared);
        state.known(plugin, all);
        if (written.isEmpty()) return Result.NOTHING;
        Set<String> notice = new LinkedHashSet<>(state.notice(plugin));
        notice.addAll(written);
        state.notice(plugin, notice);
        return new Result(Kind.NEW_SWITCHES, written.size(), written);
    }
}
