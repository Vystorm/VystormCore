package Vystorm.vystorm_core.config;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * Short config.yml for new installs (0.91.0). A new install gets only the top-level sections an owner commonly
 * changes; every other section keeps working from the jar default, stays visible and editable in the config editor,
 * and is written into config.yml only once a value of it changes (or {@code /vadmin config full} writes all of them).
 * <p>
 * How the missing sections still behave like a full file: after every load the plugin copies each top-level key that
 * is missing from the file into its in-memory configuration ({@link #fill}); Bukkit's own defaults alone would give
 * empty sections from {@code getConfigurationSection} ({@code getKeys} sees no default keys). Saving drops those
 * copies again unless a value in them changed ({@link #saveText}). Existing files are never shortened: sections that
 * are in the file stay there and still receive new keys of later versions.
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class ShortConfig {
    /** Core's short sections: the ones owners commonly change. */
    public static final List<String> CORE_SECTIONS = List.of(
            "language", "metrics", "update-check", "database", "hub", "player-menu", "menu", "messages", "branding", "setup");
    /** Read-only reference with every default and its comment, rewritten on every start. */
    public static final String REFERENCE_FILE = "config-defaults.yml";
    /** First line of the reference file. */
    public static final String REFERENCE_NOTE = "# REFERENCE ONLY - edits in this file do nothing. It is rewritten on every start with every setting of config.yml\n"
            + "# and its explanation. Change settings in config.yml or in game with /vadmin config.\n";
    /** Header of Core's short config.yml. */
    public static final List<String> CORE_HEADER = List.of(
            "Vystorm Core - config.yml (short version)",
            "Only the settings server owners change most often are listed here. Every other setting works with its default",
            "and can be changed in game: /vadmin config vystorm_core (a changed setting is then written into this file).",
            "config-defaults.yml next to this file lists every setting with its explanation (a reference: edits there do nothing).",
            "/vadmin config full writes all settings into this file and keeps your values.");

    private static final Pattern TOP_KEY = Pattern.compile("^[A-Za-z0-9_-]+:.*");
    private static final Map<Plugin, Declaration> DECLARED = Collections.synchronizedMap(new WeakHashMap<>());

    private record Declaration(Set<String> sections, List<String> header) {}

    private ShortConfig() {}

    // ------------------------------------------------------------------ declaration

    /** Marks the plugin's config.yml as short: a new file holds only these top-level sections. */
    public static void declare(Plugin owner, Collection<String> sections, List<String> header) {
        Objects.requireNonNull(owner, "owner");
        DECLARED.put(owner, new Declaration(Set.copyOf(sections), header == null ? List.of() : List.copyOf(header)));
    }

    /** The short sections of the plugin's config.yml, or null when it keeps the full file. */
    public static Set<String> sections(Plugin owner) {
        if (owner == null) return null;
        Declaration d = DECLARED.get(owner);
        return d == null ? null : d.sections();
    }

    /** The header of the plugin's short config.yml (empty when not declared). */
    public static List<String> header(Plugin owner) {
        Declaration d = owner == null ? null : DECLARED.get(owner);
        return d == null ? List.of() : d.header();
    }

    public static void forget(Plugin owner) { if (owner != null) DECLARED.remove(owner); }

    // ------------------------------------------------------------------ texts

    /**
     * The short file: {@code header} as comment lines, then the top-level blocks of {@code full} whose key is in
     * {@code sections}, each with the comment lines directly above it, in the order of the full file.
     */
    public static String shortText(String full, Collection<String> sections, List<String> header) {
        List<String> lines = List.of(full.replace("\r\n", "\n").split("\n", -1));
        StringBuilder out = new StringBuilder();
        for (String line : header) out.append(line.isEmpty() ? "#" : "# " + line).append('\n');
        for (int k = 0; k < lines.size(); k++) {
            String line = lines.get(k);
            if (!TOP_KEY.matcher(line).matches() || !sections.contains(line.substring(0, line.indexOf(':')))) continue;
            int start = k;
            while (start > 0 && lines.get(start - 1).startsWith("#")) start--;
            int end = k + 1;
            while (end < lines.size() && (lines.get(end).isEmpty() || lines.get(end).startsWith(" "))) end++;
            while (end > k + 1 && lines.get(end - 1).isBlank()) end--;
            out.append('\n');
            for (int i = start; i < end; i++) out.append(lines.get(i)).append('\n');
        }
        return out.toString();
    }

    /** The reference file: {@link #REFERENCE_NOTE} and the full default text. */
    public static String referenceText(String full) { return REFERENCE_NOTE + "\n" + full; }

    // ------------------------------------------------------------------ in memory

    /**
     * Copies every top-level key of {@code defaults} that {@code live} does not hold itself into {@code live}, with
     * its comments, so sections missing from the file behave like a full file ({@code getKeys}, sections, lists).
     *
     * @return the copied top-level keys (in the order of the defaults)
     */
    public static Set<String> fill(ConfigurationSection live, ConfigurationSection defaults) {
        if (live == null || defaults == null) return Set.of();
        Set<String> copied = new LinkedHashSet<>();
        for (String top : defaults.getKeys(false)) {
            if (live.contains(top, true)) continue;
            copy(defaults, live, top, path -> true);
            copied.add(top);
        }
        return Collections.unmodifiableSet(copied);
    }

    /**
     * Keys that YAML 1.1 reads as booleans: an unquoted {@code off:} in an older config.yml arrives as the key
     * {@code false}, so {@code screens.off} was never read from the file. Moves such a value back under its real name.
     *
     * @return true if something was moved
     */
    public static boolean repairBooleanKeys(ConfigurationSection live) {
        if (live == null) return false;
        boolean moved = false;
        for (String[] pair : new String[][] {{"screens.false", "screens.off"}}) {
            if (!live.contains(pair[0], true)) continue;
            Object value = live.get(pair[0]);
            if (!live.contains(pair[1], true)) live.set(pair[1], value instanceof List<?> list ? new ArrayList<>(list) : value);
            live.set(pair[0], null);
            moved = true;
        }
        return moved;
    }

    /**
     * The text to save for a configuration filled by {@link #fill}: every copied top-level key whose values still
     * equal the defaults is left out; a copied section with a changed value is written whole, with its comments.
     */
    public static String saveText(FileConfiguration live, ConfigurationSection defaults, Set<String> copied) {
        YamlConfiguration out = new YamlConfiguration();
        out.options().parseComments(true);
        try { out.loadFromString(live.saveToString()); }
        catch (InvalidConfigurationException impossible) { return live.saveToString(); }
        if (defaults != null && copied != null)
            for (String top : copied) if (same(live.get(top), defaults.get(top))) out.set(top, null);
        return out.saveToString();
    }

    /** Whether two values (sections compared leaf by leaf) are equal. */
    static boolean same(Object a, Object b) {
        if (a instanceof ConfigurationSection x && b instanceof ConfigurationSection y) return leaves(x).equals(leaves(y));
        if (a instanceof ConfigurationSection || b instanceof ConfigurationSection) return false;
        return Objects.equals(a, b);
    }

    private static Map<String, Object> leaves(ConfigurationSection section) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : section.getValues(true).entrySet()) if (!(e.getValue() instanceof ConfigurationSection)) out.put(e.getKey(), e.getValue());
        return out;
    }

    // ------------------------------------------------------------------ merging

    /**
     * Whether a missing default path may be added to an existing short file: its top-level key is a short section,
     * or the file already has that top-level key ({@code presentTop}, read before anything was added).
     */
    public static boolean mergeable(Set<String> sections, Set<String> presentTop, String path) {
        String top = top(path);
        return sections.contains(top) || presentTop.contains(top);
    }

    public static String top(String path) {
        int dot = path.indexOf('.');
        return dot < 0 ? path : path.substring(0, dot);
    }

    /**
     * Copies the default paths at and below {@code root} that {@code target} lacks, with comments; a value of the target
     * that blocks a path (a plain value where the default has a section) is kept.
     *
     * @return the number of values (not sections) added
     */
    public static int copy(ConfigurationSection defaults, ConfigurationSection target, String root, Predicate<String> filter) {
        int values = 0;
        List<String> paths = new ArrayList<>();
        if (defaults.contains(root)) paths.add(root);
        if (defaults.isConfigurationSection(root)) for (String child : defaults.getConfigurationSection(root).getKeys(true)) paths.add(root + "." + child);
        for (String path : paths) {
            if (!filter.test(path) || target.contains(path, true) || blocked(target, path)) continue;
            Object value = defaults.get(path);
            if (value instanceof ConfigurationSection) target.createSection(path);
            else { target.set(path, value instanceof List<?> list ? new ArrayList<>(list) : value); values++; }
            comments(defaults, target, path);
        }
        return values;
    }

    private static boolean blocked(ConfigurationSection target, String path) {
        int dot = path.lastIndexOf('.');
        while (dot > 0) {
            String parent = path.substring(0, dot);
            if (target.contains(parent, true) && !target.isConfigurationSection(parent)) return true;
            dot = parent.lastIndexOf('.');
        }
        return false;
    }

    private static void comments(ConfigurationSection defaults, ConfigurationSection target, String path) {
        try {
            List<String> above = defaults.getComments(path);
            if (!above.isEmpty()) target.setComments(path, above);
            List<String> inline = defaults.getInlineComments(path);
            if (!inline.isEmpty()) target.setInlineComments(path, inline);
        } catch (RuntimeException | LinkageError ignored) { /* comments are optional */ }
    }

    // ------------------------------------------------------------------ /vadmin config full

    /** Result of {@link #writeFull}: values added, the backup written (null when nothing changed), or a problem. */
    public record FullResult(int added, Path backup, String problem) {}

    /**
     * Adds every missing default (with its comment) to the config file on disk, keeping every value and comment that is
     * there, after a backup {@code config.yml.bak-<date>}. Refuses a file with a YAML error or with keys containing a
     * dot. Any thread (file work only; the caller reloads the configuration on the server thread).
     */
    public static FullResult writeFull(Path file, String defaultText) {
        try {
            YamlConfiguration defaults = parse(defaultText);
            if (!Files.exists(file)) {
                AtomicFiles.write(file, defaultText.getBytes(StandardCharsets.UTF_8));
                return new FullResult((int) defaults.getKeys(true).stream().filter(p -> !defaults.isConfigurationSection(p)).count(), null, null);
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            YamlConfiguration disk;
            try { disk = parse(text); }
            catch (InvalidConfigurationException invalid) { return new FullResult(0, null, YamlProblems.describe(invalid.getMessage())); }
            if (dottedKeys(text)) return new FullResult(0, null, "keys with a dot");
            int added = 0;
            for (String top : defaults.getKeys(false)) added += copy(defaults, disk, top, path -> true);
            if (added == 0) return new FullResult(0, null, null);
            Path backup = file.resolveSibling(file.getFileName() + ".bak-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")));
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Set<java.nio.file.attribute.PosixFilePermission> permissions = null;
            try { permissions = Files.getPosixFilePermissions(file); } catch (UnsupportedOperationException | IOException notPosix) { /* keep defaults */ }
            AtomicFiles.write(file, disk.saveToString().getBytes(StandardCharsets.UTF_8));
            if (permissions != null) {
                try { Files.setPosixFilePermissions(file, permissions); } catch (UnsupportedOperationException | IOException ignored) { /* best effort */ }
            }
            return new FullResult(added, backup, null);
        } catch (IOException | InvalidConfigurationException failure) {
            return new FullResult(0, null, String.valueOf(failure.getMessage()));
        }
    }

    private static YamlConfiguration parse(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        yaml.loadFromString(text);
        return yaml;
    }

    private static boolean dottedKeys(String text) {
        YamlConfiguration raw = new YamlConfiguration();
        raw.options().pathSeparator('\u001F');
        try { raw.loadFromString(text); } catch (InvalidConfigurationException invalid) { return false; }
        for (String key : raw.getKeys(true)) if (key.indexOf('.') >= 0) return true;
        return false;
    }
}
