package Vystorm.vystorm_core.compat.registry.internal;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Pure part of the registry lists (0.74.0): translation keys by the game's own naming rule, English names from the
 * server's language table (or made from the id), menu icons, and the search by name and id. Nothing here touches the
 * server. Core-internal.
 */
public final class RegistryCatalog {
    private RegistryCatalog() { }

    /**
     * What the reader found for one registry entry.
     *
     * @param id        namespaced id
     * @param bukkitKey the translation key the server API names (may be null or wrong for datapack entries)
     * @param maxLevel  enchantments: highest normal level
     */
    public record Raw(String id, String bukkitKey, int maxLevel) {}

    /** The candidate translation keys of an entry, in the order they are tried. */
    static List<String> keys(RegistryKind kind, Raw raw) {
        String ns = raw.id().contains(":") ? raw.id().substring(0, raw.id().indexOf(':')) : "minecraft";
        String path = raw.id().contains(":") ? raw.id().substring(raw.id().indexOf(':') + 1) : raw.id();
        List<String> out = new ArrayList<>(3);
        if (raw.bukkitKey() != null && !raw.bukkitKey().isBlank()) out.add(raw.bukkitKey());
        switch (kind) {
            case ITEM -> { out.add("item." + ns + "." + path); out.add("block." + ns + "." + path); }
            case ATTRIBUTE -> out.add("attribute.name." + path);   // 1.20.6 ids carry "generic." themselves
            default -> out.add(kind.keyPrefix() + "." + ns + "." + path);
        }
        return out;
    }

    /** The entry with the first key the server has a name for; without one, a name made from the id. */
    public static RegistryEntry entry(RegistryKind kind, Raw raw, VanillaLanguage lang, Predicate<String> itemExists) {
        String key = null, name = null;
        for (String k : keys(kind, raw)) {
            String text = lang.get(k);
            if (text != null && !text.isBlank()) { key = k; name = text; break; }
        }
        if (name == null) name = nameFromId(raw.id());
        return new RegistryEntry(kind, raw.id(), name, key, icon(kind, raw.id(), itemExists), Math.max(0, raw.maxLevel()));
    }

    /** {@code minecraft:generic.max_health} → {@code Max Health}; {@code diamond_sword} → {@code Diamond Sword}. */
    public static String nameFromId(String id) {
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        if (path.contains(".")) path = path.substring(path.lastIndexOf('.') + 1);
        if (path.contains("/")) path = path.substring(path.lastIndexOf('/') + 1);
        StringBuilder sb = new StringBuilder();
        for (String word : path.split("_")) {
            if (word.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.isEmpty() ? id : sb.toString();
    }

    /** An item that stands for the entry in menus; {@code itemExists} answers for an item id on this server. */
    static String icon(RegistryKind kind, String id, Predicate<String> itemExists) {
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        return switch (kind) {
            case ITEM -> id;
            case EFFECT -> "minecraft:potion";
            case ENCHANTMENT -> "minecraft:enchanted_book";
            case ENTITY_TYPE -> {
                String egg = "minecraft:" + path + "_spawn_egg";
                yield id.startsWith("minecraft:") && itemExists.test(egg) ? egg : "minecraft:name_tag";
            }
            case BIOME -> "minecraft:" + biomeIcon(path);
            case ATTRIBUTE -> "minecraft:book";
        };
    }

    /** Own small table: a block that stands for a biome. */
    static String biomeIcon(String path) {
        String[][] table = {
                {"deep_dark", "sculk"}, {"cherry", "cherry_sapling"}, {"mushroom", "red_mushroom"}, {"badlands", "red_sand"},
                {"desert", "sand"}, {"beach", "sand"}, {"ocean", "water_bucket"}, {"river", "water_bucket"},
                {"frozen", "snow_block"}, {"snow", "snow_block"}, {"ice", "snow_block"}, {"jungle", "jungle_sapling"},
                {"savanna", "acacia_sapling"}, {"taiga", "spruce_sapling"}, {"swamp", "lily_pad"}, {"dark_forest", "dark_oak_sapling"},
                {"birch", "birch_sapling"}, {"pale", "pale_oak_sapling"}, {"forest", "oak_sapling"}, {"grove", "spruce_sapling"},
                {"peaks", "stone"}, {"slopes", "stone"}, {"hills", "stone"}, {"stony", "stone"}, {"dripstone", "pointed_dripstone"},
                {"lush", "moss_block"}, {"basalt", "basalt"}, {"crimson", "crimson_fungus"}, {"warped", "warped_fungus"},
                {"soul", "soul_sand"}, {"nether", "netherrack"}, {"end", "end_stone"}, {"void", "barrier"}};
        for (String[] row : table) if (path.contains(row[0])) return row[1];
        return "grass_block";
    }

    /** Lower-case form used to compare names and ids (underscores and dots read as spaces). */
    static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replace('_', ' ').replace('.', ' ').trim();
    }

    /**
     * Entries that match {@code query} by English name or id, best first: exact id, name or id starting with the
     * query, a word of the name starting with it, then anywhere. Blank query = all in name order.
     */
    public static List<RegistryEntry> search(List<RegistryEntry> all, String query, int limit) {
        int max = limit <= 0 ? Integer.MAX_VALUE : limit;
        String q = query == null ? "" : norm(query.startsWith("minecraft:") ? query.substring(10) : query);
        if (q.isEmpty()) return all.stream().sorted(Comparator.comparing(RegistryEntry::name, String.CASE_INSENSITIVE_ORDER)).limit(max).toList();
        record Hit(RegistryEntry e, int score) {}
        List<Hit> hits = new ArrayList<>();
        for (RegistryEntry e : all) {
            String id = norm(e.shortId()), full = norm(e.id()), name = norm(e.name());
            int score;
            if (id.equals(q) || full.equals(q) || name.equals(q)) score = 0;
            else if (name.startsWith(q) || id.startsWith(q)) score = 1;
            else if ((" " + name).contains(" " + q) || (" " + id).contains(" " + q)) score = 2;
            else if (name.contains(q) || full.contains(q)) score = 3;
            else continue;
            hits.add(new Hit(e, score));
        }
        hits.sort(Comparator.comparingInt(Hit::score).thenComparing(h -> h.e().name(), String.CASE_INSENSITIVE_ORDER));
        return hits.stream().limit(max).map(Hit::e).toList();
    }
}
