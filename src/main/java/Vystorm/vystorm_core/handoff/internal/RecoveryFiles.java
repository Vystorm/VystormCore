package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A player's last snapshot when his final save failed ({@code handoff/recovery/<uuid>-<time>.yml}). Never merged
 * automatically; an admin restores one with {@code /vnet handoff restore <file>} while the player is offline.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class RecoveryFiles {
    public record Recovery(UUID player, String server, long epoch, long time, String reason, List<HandoffStore.SectionWrite> sections) {}

    private final Path folder;

    public RecoveryFiles(Path folder) { this.folder = folder; }

    public Path folder() { return folder; }

    public Path write(Recovery recovery) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("player", recovery.player().toString());
        yaml.set("server", recovery.server());
        yaml.set("epoch", recovery.epoch());
        yaml.set("time", recovery.time());
        yaml.set("reason", recovery.reason());
        int i = 0;
        for (HandoffStore.SectionWrite write : recovery.sections()) {
            String base = "sections.s" + (i++);
            yaml.set(base + ".owner", write.owner());
            yaml.set(base + ".section", write.section());
            yaml.set(base + ".schema", write.schema());
            yaml.set(base + ".data-version", write.dataVersion());
            yaml.set(base + ".writer", write.writer());
            yaml.set(base + ".payload", Base64.getEncoder().encodeToString(write.payload()));
        }
        Path file = folder.resolve(recovery.player() + "-" + recovery.time() + ".yml");
        Files.createDirectories(folder);
        AtomicFiles.write(file, yaml);
        return file;
    }

    public Recovery read(Path file) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file));
        } catch (InvalidConfigurationException broken) {
            throw new IOException("unreadable recovery file " + file.getFileName() + ": " + broken.getMessage());
        }
        List<HandoffStore.SectionWrite> sections = new ArrayList<>();
        ConfigurationSection all = yaml.getConfigurationSection("sections");
        if (all != null) for (String key : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null) continue;
            sections.add(new HandoffStore.SectionWrite(s.getString("owner", ""), s.getString("section", ""), s.getInt("schema"),
                    s.getInt("data-version"), s.getString("writer", ""), Base64.getDecoder().decode(s.getString("payload", ""))));
        }
        try {
            return new Recovery(UUID.fromString(yaml.getString("player", "")), yaml.getString("server", ""), yaml.getLong("epoch"),
                    yaml.getLong("time"), yaml.getString("reason", ""), sections);
        } catch (IllegalArgumentException broken) {
            throw new IOException("recovery file " + file.getFileName() + " names no player");
        }
    }

    /** Open recovery files (not yet restored), oldest first. */
    public List<Path> list() {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList();
        } catch (IOException failure) {
            return List.of();
        }
    }

    /** Resolves a file name given by an admin inside the folder only (no paths). */
    public Path resolve(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.-]{1,128}")) throw new IllegalArgumentException("bad file name");
        return folder.resolve(name.endsWith(".yml") ? name : name + ".yml");
    }

    /** Marks a restored file so it is not listed again ({@code .yml.restored}). */
    public void markRestored(Path file) throws IOException {
        Files.move(file, file.resolveSibling(file.getFileName() + ".restored"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
