package Vystorm.vystorm_core._uiMethods.settings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Remembers per plugin whether its first-run setup is still open ({@code setup-state.yml}). A plugin first seen without
 * a config is a new install and stays {@link Status#PENDING} across restarts; one first seen with a config is an existing
 * install and is never nagged. A damaged file is left untouched and nothing counts as pending. @since 0.54.0
 *
 * <p>0.84.0: also the gameplay switches Core already knows per plugin ({@code known}, so a switch added by a later
 * update can be told apart) and the new switches an admin has not been told about yet ({@code notice}).
 *
 * <p>0.85.0: {@code migrated} records per plugin that the one-time "everything on" check ran.
 */
final class SetupState {
    enum Status { PENDING, EXISTING, DONE, SKIPPED }
    private final Path file;
    private final YamlConfiguration data = new YamlConfiguration();
    private boolean damaged;

    SetupState(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try { data.loadFromString(Files.readString(file)); }
        catch (IOException | InvalidConfigurationException | RuntimeException e) { damaged = true; }
    }
    private static String id(String plugin) { return plugin.toLowerCase(Locale.ROOT).replace('.', '_'); }
    private static String key(String plugin) { return "plugins." + id(plugin); }

    boolean damaged() { return damaged; }
    Status status(String plugin) {
        String raw = data.getString(key(plugin));
        if (raw == null) return null;
        try { return Status.valueOf(raw.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return Status.EXISTING; }
    }
    /** First sighting of a plugin with a {@code setup.yml}; later sightings change nothing. */
    void observe(String plugin, boolean hadConfig) throws IOException {
        if (damaged || status(plugin) != null) return;
        mark(plugin, hadConfig ? Status.EXISTING : Status.PENDING);
    }
    boolean pending(String plugin) { return !damaged && status(plugin) == Status.PENDING; }
    boolean promptDue(String plugin, long now) {
        return pending(plugin) && now >= data.getLong("snooze." + key(plugin));
    }

    void snooze(String plugin, long until) throws IOException {
        if (damaged) throw new IOException("Setup state needs repair");
        data.set("snooze." + key(plugin), until);
        save();
    }
    void mark(String plugin, Status status) throws IOException {
        if (damaged) return;
        data.set(key(plugin), status.name().toLowerCase(Locale.ROOT));
        save();
    }

    /** The gameplay switches ({@code file:path}) Core has seen for this plugin; null before the first record. @since 0.84.0 */
    Set<String> known(String plugin) {
        if (!data.isList("known." + id(plugin))) return null;
        return new LinkedHashSet<>(data.getStringList("known." + id(plugin)));
    }
    void known(String plugin, Collection<String> switches) throws IOException {
        if (damaged) return;
        data.set("known." + id(plugin), new ArrayList<>(switches));
        save();
    }
    /** New gameplay switches that were written off and no admin was told about yet. @since 0.84.0 */
    List<String> notice(String plugin) { return data.getStringList("notice." + id(plugin)); }
    void notice(String plugin, Collection<String> switches) throws IOException {
        if (damaged) return;
        data.set("notice." + id(plugin), switches.isEmpty() ? null : new ArrayList<>(switches));
        save();
    }

    /** The Core version that ran the one-time "everything on" check for this plugin; null before it ran. @since 0.85.0 */
    String migrated(String plugin) { return data.getString("migrated." + id(plugin)); }
    void migrated(String plugin, String version) throws IOException {
        if (damaged) return;
        data.set("migrated." + id(plugin), version);
        save();
    }

    private void save() throws IOException { Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.write(file, data); }
}
