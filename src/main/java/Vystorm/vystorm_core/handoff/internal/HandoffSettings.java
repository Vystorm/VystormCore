package Vystorm.vystorm_core.handoff.internal;

import org.bukkit.configuration.ConfigurationSection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

/**
 * {@code player-handoff} in Core's {@code config.yml}. Values out of range are clamped.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public record HandoffSettings(boolean enabled, long waitMillis, boolean takeOverAfterWait, long leaseMillis,
                              long autosaveMillis, boolean freeze, String serverId, int minWriterDataVersion) {

    public static HandoffSettings defaults() {
        return new HandoffSettings(true, 10_000, true, 45_000, 60_000, true, "", 0);
    }

    public static HandoffSettings from(ConfigurationSection section) {
        if (section == null) return defaults();
        String timeout = section.getString("on-timeout", "take-over").trim().toLowerCase(Locale.ROOT);
        return new HandoffSettings(
                section.getBoolean("enabled", true),
                clamp(section.getLong("wait-seconds", 10), 1, 120) * 1000,
                !timeout.equals("deny"),
                clamp(section.getLong("lease-seconds", 45), 15, 600) * 1000,
                clamp(section.getLong("autosave-seconds", 60), 10, 3600) * 1000,
                section.getBoolean("freeze-until-ready", true),
                section.getString("server-id", "").trim(),
                (int) clamp(section.getLong("min-writer-data-version", 0), 0, Integer.MAX_VALUE));
    }

    /** Renewal period: a third of the lease, so two missed renewals still keep the lock. */
    public long renewMillis() { return Math.max(5_000, leaseMillis / 3); }

    private static long clamp(long value, long min, long max) { return Math.max(min, Math.min(max, value)); }

    /**
     * This server's id in the lock table: the configured one, else the proxy's name for it, else an id generated once
     * and kept in {@code handoff/server.properties}. The stored id is bound to the server folder, so a copied server
     * folder gets its own id instead of stealing locks of the original.
     */
    public static String resolveServerId(String configured, String networkName, Path dataFolder, Path serverRoot) {
        String id = valid(configured) ? configured : valid(networkName) ? networkName : null;
        if (id != null) return id;
        Path file = dataFolder.resolve("handoff").resolve("server.properties");
        String root = serverRoot.toAbsolutePath().normalize().toString();
        Properties stored = new Properties();
        try {
            if (Files.exists(file)) try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { stored.load(in); }
        } catch (IOException | IllegalArgumentException unreadable) {
            stored.clear();
        }
        String storedId = stored.getProperty("id", "");
        if (valid(storedId) && root.equals(stored.getProperty("folder", ""))) return storedId;
        String fresh = "srv-" + UUID.randomUUID().toString().substring(0, 8);
        stored.setProperty("id", fresh);
        stored.setProperty("folder", root);
        try {
            Files.createDirectories(file.getParent());
            try (var out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                stored.store(out, "Vystorm Core player hand-off: id of this server in the lock table (bound to this folder)");
            }
        } catch (IOException failure) {
            // still usable for this run
        }
        return fresh;
    }

    static boolean valid(String id) { return id != null && id.matches("[A-Za-z0-9_.:-]{1,64}"); }
}
