package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/**
 * Live options for LIST params: Core's own ({@code worlds}, {@code mobs}) and the ones an add-on registered with its
 * menu ({@link MenuSource}: homes, warps, regions, groups, NPCs ...). Empty means "not available here": the menu then
 * lets the player type the value instead.
 */
interface Sources {
    int MAX = 200;

    Optional<List<String>> values(String source, Player player);

    /** How a value of {@code source} is shown (an NPC id as "#12 Bob"); the value itself by default. */
    default String label(String source, String value) { return value; }

    /** The real sources of a running server: Core's built-ins and the add-on's {@code extra} sources. */
    static Sources live(Logger log, Map<String, MenuSource> extra) {
        Map<String, MenuSource> own = Map.copyOf(extra);
        return new Sources() {
            @Override public Optional<List<String>> values(String source, Player player) {
                try {
                    MenuSource added = own.get(source);
                    if (added != null) {
                        Optional<List<String>> values = added.values(player);
                        return values == null ? Optional.empty() : values.map(Sources::capped);
                    }
                    return switch (source) {
                        case "worlds" -> Optional.of(sorted(Bukkit.getWorlds().stream().map(World::getName).toList()));
                        case "mobs" -> Optional.of(mobs());
                        default -> Optional.empty();
                    };
                } catch (RuntimeException | LinkageError failure) {
                    log.log(Level.FINE, "Source " + source + " not available", failure);
                    return Optional.empty();
                }
            }

            @Override public String label(String source, String value) {
                MenuSource added = own.get(source);
                if (added == null) return value;
                try {
                    String label = added.label(value);
                    return label == null ? value : label;
                } catch (RuntimeException | LinkageError failure) { return value; }
            }
        };
    }

    /** Living, spawnable entity types except the player, as their lower-case names (disguises, NPC types). */
    static List<String> mobs() {
        List<String> names = new ArrayList<>();
        for (EntityType type : EntityType.values()) {
            if (type == EntityType.PLAYER || type == EntityType.UNKNOWN || !type.isAlive() || !type.isSpawnable()) continue;
            names.add(type.name().toLowerCase(java.util.Locale.ROOT));
        }
        return sorted(names);
    }

    /** Numbers in numeric order (NPC ids), capped. */
    static List<String> numeric(java.util.Collection<String> values) {
        List<String> list = new ArrayList<>(values);
        list.sort(java.util.Comparator.comparingLong(v -> { try { return Long.parseLong(v); } catch (NumberFormatException e) { return Long.MAX_VALUE; } }));
        return capped(list);
    }

    static List<String> sorted(java.util.Collection<String> values) {
        TreeSet<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String value : values) if (value != null && !value.isBlank()) set.add(value);
        return capped(new ArrayList<>(set));
    }

    static List<String> capped(List<String> values) {
        return List.copyOf(values.size() > MAX ? values.subList(0, MAX) : values);
    }

    /** Static options for tests. */
    static Sources of(Function<String, List<String>> values) {
        return (source, player) -> Optional.ofNullable(values.apply(source));
    }
}
