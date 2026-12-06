package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import Vystorm.vystorm_core.packet.looks.LookFamily;
import Vystorm.vystorm_core.packet.looks.LookShape;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Reservations use full namespaced keys (including dots) and canonical state strings. A shaped reservation (0.82.0)
 * has {@code shape} instead of {@code family} and the carrier block type (e.g. {@code minecraft:waxed_cut_copper_stairs})
 * as its state.
 */
public record LookStore(Path file) {
    record Reservation(LookFamily family, String state, LookShape shape) {
        Reservation(LookFamily family, String state) { this(family, state, null); }
    }
    Map<String, Reservation> load() {
        var result = new TreeMap<String, Reservation>();
        if (Files.notExists(file)) return result;
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('|');
        try {
            yaml.loadFromString(Files.readString(file));
            for (String key : yaml.getKeys(false)) {
                String shape = yaml.getString(key + "|shape");
                String state = Objects.requireNonNull(yaml.getString(key + "|state"));
                result.put(key, shape != null ? new Reservation(null, state, LookShape.valueOf(shape))
                        : new Reservation(LookFamily.valueOf(yaml.getString(key + "|family")), state));
            }
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            throw new IllegalStateException("Cannot read " + file.getFileName(), e);
        }
        return result;
    }
    void save(Map<String, Reservation> reservations) {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('|');
        reservations.forEach((key, r) -> {
            if (r.shape() != null) yaml.set(key + "|shape", r.shape().name());
            else yaml.set(key + "|family", r.family().name());
            yaml.set(key + "|state", r.state());
        });
        try { AtomicFiles.write(file, yaml); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
