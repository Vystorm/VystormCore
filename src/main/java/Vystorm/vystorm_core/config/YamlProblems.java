package Vystorm.vystorm_core.config;

import java.io.File;
import java.io.IOException;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Tells whether a YAML file on disk can be read (0.66.1). Bukkit's {@code reloadConfig()} only logs a syntax error and
 * leaves an empty configuration; a {@code saveConfig()} after that writes only the few values set since, and the
 * admin's whole file is gone. Code that saves a config it did not just read successfully asks here first.
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class YamlProblems {
    private static final Pattern MARK = Pattern.compile("line (\\d+), column (\\d+)");

    private YamlProblems() {}

    /** Null when the file is missing or valid YAML; otherwise "line L, column C: problem" (or the reader's message). */
    public static String problem(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            new YamlConfiguration().load(file);
            return null;
        } catch (InvalidConfigurationException invalid) {
            return describe(invalid.getMessage());
        } catch (IOException | RuntimeException unreadable) {
            return String.valueOf(unreadable.getMessage());
        }
    }

    /**
     * True (and the sender and the console are told why) when the plugin's {@code config.yml} has a YAML error, so a
     * command must not change and save it: {@code saveConfig()} would replace the admin's file with the few values set.
     */
    public static boolean refusedSave(org.bukkit.command.CommandSender sender, org.bukkit.plugin.Plugin plugin) {
        String broken = problem(new File(plugin.getDataFolder(), "config.yml"));
        if (broken == null) return false;
        plugin.getLogger().severe("config.yml could not be read (" + broken + "); nothing was saved, the file is left unchanged.");
        try { Vystorm.vystorm_core.lang.Localization.get().core().send(sender, "config-broken-not-saved", "file", "config.yml", "problem", broken); }
        catch (RuntimeException | LinkageError noLang) { if (sender != null) sender.sendMessage("config.yml could not be read (" + broken + "); nothing was saved."); }
        return true;
    }

    // ------------------------------------------------------------------ api.data().yaml() (0.91.0)

    /** Null when the text is valid YAML, else "line L, column C: problem". */
    public static String problemInText(String text) {
        try {
            new YamlConfiguration().loadFromString(text == null ? "" : text);
            return null;
        } catch (InvalidConfigurationException invalid) {
            return describe(invalid.getMessage());
        }
    }

    /** Strict load with comments; a missing file is empty; a YAML error throws with "line L, column C: problem". */
    public static YamlConfiguration loadStrict(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        if (file == null || !file.isFile()) return yaml;
        String text = java.nio.file.Files.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
        try { yaml.loadFromString(text); }
        catch (InvalidConfigurationException invalid) { throw new InvalidConfigurationException(describe(invalid.getMessage()), invalid); }
        return yaml;
    }

    /** Copies a broken file aside (an identical earlier copy is reused) and logs it; null when missing, valid or failed. */
    public static File backupBroken(File file, Logger log) {
        String problem = problem(file);
        if (problem == null) return null;
        java.nio.file.Path source = file.toPath();
        try {
            byte[] content = java.nio.file.Files.readAllBytes(source);
            File[] siblings = file.getAbsoluteFile().getParentFile().listFiles((dir, name) -> name.startsWith(file.getName() + ".broken-"));
            if (siblings != null) {
                java.util.Arrays.sort(siblings);
                for (File old : siblings)
                    if (old.isFile() && java.util.Arrays.equals(content, java.nio.file.Files.readAllBytes(old.toPath()))) return old;
            }
            String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            java.nio.file.Path copy = source.resolveSibling(file.getName() + ".broken-" + stamp);
            for (int n = 2; java.nio.file.Files.exists(copy); n++) copy = source.resolveSibling(file.getName() + ".broken-" + stamp + "-" + n);
            java.nio.file.Files.copy(source, copy, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
            if (log != null) log.severe(file.getName() + " has a YAML error at " + problem + "; it was copied to " + copy.getFileName()
                    + " before it is written again.");
            return copy.toFile();
        } catch (IOException | RuntimeException failure) {
            if (log != null) log.severe(file.getName() + " has a YAML error at " + problem + " and could not be copied (" + failure.getMessage() + ").");
            return null;
        }
    }

    /** A data file: a broken one is copied aside first and an empty configuration comes back; never null. */
    public static YamlConfiguration loadData(File file, Logger log) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (file == null || !file.isFile()) return yaml;
        if (problem(file) != null) { backupBroken(file, log); return yaml; }
        try { return loadStrict(file); }
        catch (IOException | InvalidConfigurationException | RuntimeException unreadable) {
            if (log != null) log.severe(file.getName() + " could not be read (" + unreadable.getMessage() + ").");
            return yaml;
        }
    }

    /** reloadConfig() only for a valid config.yml; returns the problem or null. */
    public static String safeReload(org.bukkit.plugin.Plugin plugin, boolean keepLastGood) {
        File file = new File(plugin.getDataFolder(), "config.yml");
        java.nio.file.Path lastGood = file.toPath().resolveSibling("config.last-good.yml");
        String problem = problem(file);
        if (problem == null) {
            plugin.reloadConfig();
            if (keepLastGood && file.isFile()) {
                try {
                    java.nio.file.Path temp = java.nio.file.Files.createTempFile(lastGood.getParent(), "config-last-good-", ".tmp");
                    try {
                        java.nio.file.Files.copy(file.toPath(), temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        if (problem(temp.toFile()) == null)
                            java.nio.file.Files.move(temp, lastGood, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } finally {
                        java.nio.file.Files.deleteIfExists(temp);
                    }
                } catch (IOException failure) {
                    plugin.getLogger().warning("Cannot update config.last-good.yml: " + failure.getMessage());
                }
            }
            return null;
        }
        if (keepLastGood && java.nio.file.Files.isRegularFile(lastGood)) {
            try {
                plugin.getConfig().load(lastGood.toFile());
                plugin.getLogger().severe("config.yml has a YAML error at " + problem + ". The file was not changed; the settings of "
                        + "config.last-good.yml are used. Fix config.yml and reload.");
                return problem;
            } catch (IOException | InvalidConfigurationException | RuntimeException failure) {
                plugin.getLogger().severe("Cannot use config.last-good.yml: " + failure.getMessage());
            }
        }
        plugin.getLogger().severe("config.yml has a YAML error at " + problem + ". The file was not changed; the settings in use "
                + "stay active (at start: the defaults). Fix the file and reload.");
        return problem;
    }

    /** saveConfig() unless config.yml has a YAML error. */
    public static boolean safeSave(org.bukkit.plugin.Plugin plugin) {
        String problem = problem(new File(plugin.getDataFolder(), "config.yml"));
        if (problem == null) { plugin.saveConfig(); return true; }
        plugin.getLogger().severe("config.yml has a YAML error at " + problem + "; the change was not saved to the file. Fix the file and reload.");
        return false;
    }

    /** SnakeYAML's message reduced to the position of the problem (its last mark) and the first line of the problem. */
    static String describe(String message) {
        if (message == null) return "unreadable YAML";
        // "<what>\n in 'reader', line L, column C:\n <snippet>\n ^" once for the context and once for the problem
        String at = null, problem = null, before = null;
        for (String line : message.split("\\R")) {
            String t = line.strip();
            Matcher m = MARK.matcher(t);
            if (m.find()) { at = "line " + m.group(1) + ", column " + m.group(2); problem = before; }
            if (!t.isEmpty()) before = t;
        }
        if (problem != null && problem.matches("^[\\w.$]+(Exception|Error): .*")) problem = problem.substring(problem.indexOf(": ") + 2);
        if (at == null) return problem == null ? message.strip() : problem;
        return problem == null ? at : at + ": " + problem;
    }
}
