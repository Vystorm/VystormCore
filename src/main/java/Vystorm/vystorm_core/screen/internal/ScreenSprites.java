package Vystorm.vystorm_core.screen.internal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps a material to a texture sprite of the 26.x client (since 0.57.0), for icons drawn as text ({@code object}
 * components). Icons as text belong to the same see-through layer as the rest of a screen, so the black backdrop
 * cannot hide them. The list of sprite names ships in {@code screens/sprites.txt} (names only).
 */
public final class ScreenSprites {
    /** Atlas and sprite, e.g. {@code minecraft:items} + {@code item/diamond}. */
    public record Sprite(String atlas, String sprite) { }

    static final Sprite FALLBACK = new Sprite("minecraft:items", "item/paper");
    private static final Set<String> KNOWN = loadNames();
    private static final ConcurrentHashMap<String, Sprite> CACHE = new ConcurrentHashMap<>();
    private static final List<String> PREFIXES = List.of("waxed_", "infested_", "petrified_");
    private static final List<String> SHAPES = List.of("_fence_gate", "_pressure_plate", "_button", "_stairs", "_slab", "_fence", "_wall");
    private static final List<String> BASE_ENDINGS = List.of("_planks", "s", "_block", "");

    private ScreenSprites() { }

    static Set<String> known() {
        return KNOWN;
    }

    private static Set<String> loadNames() {
        Set<String> loaded = new HashSet<>();
        try (InputStream in = ScreenSprites.class.getClassLoader().getResourceAsStream("screens/sprites.txt")) {
            if (in != null) try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                reader.lines().map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).forEach(loaded::add);
            }
        } catch (IOException ignored) { }
        return Set.copyOf(loaded);
    }

    /** The best sprite for a material name like {@code COMPASS} or {@code GRASS_BLOCK}. */
    public static Sprite of(String material) {
        return material == null ? FALLBACK : CACHE.computeIfAbsent(material, name -> of(name, KNOWN));
    }

    /**
     * True when a screen can show the material with a direct or derived sprite, or a player head glyph.
     * @since 0.65.0
     */
    public static boolean has(String material) {
        // 0.71.0: player heads are drawn as a player object glyph (ScreenHeads)
        return "PAPER".equalsIgnoreCase(material) || (material != null && ScreenHeads.isHeadName(material)) || !FALLBACK.equals(of(material));
    }

    static Sprite of(String material, Set<String> names) {
        if (material == null) return FALLBACK;
        String n = material.toLowerCase(Locale.ROOT);
        Sprite sprite = candidate(n, names);
        if (sprite != null) return sprite;
        for (String prefix : PREFIXES) {
            if (n.startsWith(prefix)) {
                n = n.substring(prefix.length());
                sprite = candidate(n, names);
                if (sprite != null) return sprite;
            }
        }
        for (String suffix : SHAPES) {
            if (!n.endsWith(suffix)) continue;
            String base = n.substring(0, n.length() - suffix.length());
            for (String ending : BASE_ENDINGS) {
                sprite = candidate(base + ending, names);
                if (sprite != null) return sprite;
            }
            return FALLBACK;
        }
        if (n.endsWith("_bed")) {
            sprite = direct(n + "_head_up", names);
            if (sprite != null) return sprite;
        }
        int split = n.lastIndexOf('_');
        if (split < 0) return FALLBACK;
        String base = n.substring(0, split);
        String derived = switch (n.substring(split + 1)) {
            case "wood" -> base + "_log";
            case "hyphae" -> base + "_stem";
            case "bed", "carpet", "banner" -> base + "_wool";
            case "chest" -> base.endsWith("_copper") ? base : null;
            case "statue" -> n.endsWith("_copper_golem_statue") ? n.substring(0, n.length() - "_golem_statue".length()) : null;
            default -> null;
        };
        sprite = derived == null ? null : direct(derived, names);
        return sprite == null ? FALLBACK : sprite;
    }

    private static Sprite candidate(String n, Set<String> names) {
        Sprite sprite = direct(n, names);
        if (sprite != null) return sprite;
        String alias = switch (n) {
            case "chest", "trapped_chest" -> "chest_minecart";
            case "ender_chest" -> "obsidian";
            case "copper_chest", "copper_golem_statue" -> "copper_block";
            case "crossbow" -> "crossbow_standby";
            case "tipped_arrow" -> "arrow";
            case "enchanted_golden_apple" -> "golden_apple";
            case "debug_stick" -> "stick";
            case "sticky_piston" -> "piston_top_sticky";
            case "trial_spawner" -> "trial_spawner_side_inactive";
            case "test_block" -> "test_block_start";
            case "dried_ghast" -> "dried_ghast_hydration_0_north";
            case "light_weighted_pressure_plate" -> "gold_block";
            case "heavy_weighted_pressure_plate" -> "iron_block";
            case "moss_carpet" -> "moss_block";
            case "smooth_quartz" -> "quartz_block_bottom";
            case "smooth_sandstone" -> "sandstone_top";
            case "smooth_red_sandstone" -> "red_sandstone_top";
            case "creeper_head" -> "creeper_spawn_egg";
            case "zombie_head" -> "zombie_spawn_egg";
            case "skeleton_skull" -> "skeleton_spawn_egg";
            case "wither_skeleton_skull" -> "wither_skeleton_spawn_egg";
            case "piglin_head" -> "piglin_spawn_egg";
            case "dragon_head" -> "ender_dragon_spawn_egg";
            case "suspicious_sand", "suspicious_gravel" -> n + "_0";
            default -> null;
        };
        return alias == null ? null : direct(alias, names);
    }

    private static Sprite direct(String n, Set<String> names) {
        for (String item : List.of("item/" + n, "item/" + n + "_00")) if (names.contains(item)) return new Sprite("minecraft:items", item);
        String block = n.endsWith("_block") && !names.contains("block/" + n) ? n.substring(0, n.length() - 6) : n;
        for (String b : List.of("block/" + n, "block/" + n + "_top", "block/" + n + "_front", "block/" + n + "_side", "block/" + block, "block/" + block + "_top"))
            if (names.contains(b)) return new Sprite("minecraft:blocks", b);
        return null;
    }
}
