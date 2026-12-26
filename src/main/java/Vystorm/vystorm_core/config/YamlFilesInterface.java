package Vystorm.vystorm_core.config;

import java.io.File;
import java.io.IOException;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * Strict YAML checks for config and data files, reached through {@code api.data().yaml()}.
 * <p>
 * Bukkit's {@code reloadConfig()} and {@code YamlConfiguration.loadConfiguration(..)} only log a syntax error and hand
 * back an EMPTY configuration; a save after that replaces the admin's whole file with the few values set since. These
 * methods read strictly first, name the problem as {@code "line L, column C: problem"}, keep a copy of a broken file
 * before anything writes it again, and refuse to reload from or save over a broken config.yml.
 * <p>
 * Every method has a default body; an own implementation of the owning manager may return a replacement that
 * overrides single methods. Thread: any, except {@link #safeReload} and {@link #safeSave} (the thread that may touch
 * the plugin's configuration, normally the server thread).
 *
 * @since 0.91.0
 */
public interface YamlFilesInterface {
    /** The default. Plugins use {@code api.data().yaml()}. */
    YamlFilesInterface DEFAULT = new YamlFilesInterface() {};

    /** Null when the file is missing or valid YAML, else {@code "line L, column C: problem"} (or the reader's message). */
    default String problem(File file) { return YamlProblems.problem(file); }

    /** Null when the text is valid YAML, else {@code "line L, column C: problem"}. */
    default String problemInText(String text) { return YamlProblems.problemInText(text); }

    /**
     * Loads a YAML file strictly, comments included. A missing file gives an empty configuration.
     *
     * @throws InvalidConfigurationException on a YAML error; the message is {@code "line L, column C: problem"}
     * @throws IOException when the file cannot be read
     */
    default YamlConfiguration loadStrict(File file) throws IOException, InvalidConfigurationException { return YamlProblems.loadStrict(file); }

    /**
     * Copies a file with a YAML error to {@code <name>.broken-<yyyyMMdd-HHmmss>} next to it and logs a severe line that
     * names the problem and the copy. The original stays. An earlier copy with the same content is reused, so
     * restarts do not pile up copies.
     *
     * @return the copy, or null when the file is missing or valid, or the copy failed (logged)
     */
    default File backupBroken(File file, Logger log) { return YamlProblems.backupBroken(file, log); }

    /**
     * Reads a data file the plugin writes again later. A file with a YAML error is first copied aside
     * ({@link #backupBroken}), so the next save cannot lose it, and an empty configuration is returned. Never null.
     */
    default YamlConfiguration loadData(File file, Logger log) { return YamlProblems.loadData(file, log); }

    /**
     * The first step of start and reload: {@code plugin.reloadConfig()} only when {@code config.yml} is valid. A broken
     * file is left untouched and reported (severe, once per call): nothing is read, so on a reload the settings in use
     * stay active, and at start the jar defaults apply.
     *
     * @return the problem, or null when the file was read
     */
    default String safeReload(Plugin plugin) { return YamlProblems.safeReload(plugin, false); }

    /**
     * {@link #safeReload(Plugin)}; with {@code keepLastGood} every successful read also keeps a copy
     * {@code config.last-good.yml}, and a broken config.yml loads that copy into the plugin's configuration instead.
     */
    default String safeReload(Plugin plugin, boolean keepLastGood) { return YamlProblems.safeReload(plugin, keepLastGood); }

    /**
     * {@code plugin.saveConfig()} unless {@code config.yml} has a YAML error (then nothing is written, a severe line is
     * logged and the change stays in memory until the next restart).
     *
     * @return true when the file was written
     */
    default boolean safeSave(Plugin plugin) { return YamlProblems.safeSave(plugin); }
}
