package Vystorm.vystorm_core.compat.registry.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Registry lists (0.74.0) on both API shapes: Paper 1.20.6 (Bukkit {@code getTranslationKey()}, enum-like attributes
 * with {@code generic.} ids, only {@code EFFECT}) and 26.x (Paper {@code translationKey()}, plain attribute ids, the
 * effects under {@code MOB_EFFECT} only here to prove the second field name), read by the same reflection.
 */
class RegistryListsTest {

    /** A registry element of the 1.20.6 shape: Bukkit method names. */
    public static final class Old {
        private final String key;
        private final String translation;
        private final Boolean item, legacy, spawnable;
        private final int max;
        Old(String key, String translation, Boolean item, Boolean legacy, Boolean spawnable, int max) {
            this.key = key; this.translation = translation; this.item = item; this.legacy = legacy; this.spawnable = spawnable; this.max = max;
        }
        public Object getKey() { return key; }
        public String getTranslationKey() { return translation; }
        public boolean isItem() { return item == null || item; }
        public boolean isLegacy() { return legacy != null && legacy; }
        public boolean isSpawnable() { return spawnable != null && spawnable; }
        public int getMaxLevel() { return max; }
    }

    /** A registry element of the 26.x shape: Paper's {@code translationKey()}, {@code key()}. */
    public static final class New {
        private final String key;
        private final String translation;
        private final int max;
        New(String key, String translation, int max) { this.key = key; this.translation = translation; this.max = max; }
        public Object key() { return key; }
        public String translationKey() { return translation; }
        public boolean isSpawnable() { return true; }
        public int getMaxLevel() { return max; }
    }

    /** The server's language table stand-in (a few keys, as the server jar would have them). */
    static VanillaLanguage language(Map<String, String> texts) {
        return new VanillaLanguage() {
            @Override public boolean has(String key) { return texts.containsKey(key); }
            @Override public String get(String key) { return texts.get(key); }
        };
    }

    static final Map<String, String> TEXTS = Map.of(
            "item.minecraft.diamond_sword", "Diamond Sword", "block.minecraft.stone", "Stone", "item.minecraft.apple", "Apple",
            "effect.minecraft.speed", "Speed", "effect.minecraft.slowness", "Slowness",
            "enchantment.minecraft.sharpness", "Sharpness", "entity.minecraft.zombie", "Zombie",
            "attribute.name.generic.max_health", "Max Health", "attribute.name.max_health", "Max Health", "biome.minecraft.plains", "Plains");

    static RegistryService shape1206() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("MATERIAL", List.of(new Old("minecraft:diamond_sword", "item.minecraft.diamond_sword", true, false, null, 0),
                new Old("minecraft:stone", "block.minecraft.stone", true, false, null, 0),
                new Old("minecraft:air", "block.minecraft.air", true, false, null, 0),
                new Old("minecraft:legacy_stone", null, true, true, null, 0),
                new Old("minecraft:water", "block.minecraft.water", false, false, null, 0),
                new Old("minecraft:apple", "item.minecraft.apple", true, false, null, 0),
                new Old("minecraft:zombie_spawn_egg", "item.minecraft.zombie_spawn_egg", true, false, null, 0)));
        fields.put("EFFECT", List.of(new Old("minecraft:speed", "effect.minecraft.speed", null, null, null, 0)));
        fields.put("ENCHANTMENT", List.of(new Old("minecraft:sharpness", "enchantment.minecraft.sharpness", null, null, null, 5)));
        fields.put("ENTITY_TYPE", List.of(new Old("minecraft:zombie", "entity.minecraft.zombie", null, null, true, 0),
                new Old("minecraft:player", "entity.minecraft.player", null, null, true, 0),
                new Old("minecraft:lightning_bolt", "entity.minecraft.lightning_bolt", null, null, false, 0)));
        fields.put("ATTRIBUTE", List.of(new Old("minecraft:generic.max_health", null, null, null, null, 0)));
        fields.put("BIOME", List.of(new Old("minecraft:plains", null, null, null, null, 0), new Old("minecraft:custom", null, null, null, null, 0)));
        return new RegistryService(new RegistryReader(fields::get), language(TEXTS));
    }

    static RegistryService shape26() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("MOB_EFFECT", List.of(new New("minecraft:speed", "effect.minecraft.speed", 0), new New("minecraft:slowness", "effect.minecraft.slowness", 0)));
        fields.put("ENCHANTMENT", List.of(new New("minecraft:sharpness", "enchantment.minecraft.sharpness", 5),
                new New("mypack:soulbound", "enchantment.mypack.soulbound", 1)));
        fields.put("ATTRIBUTE", List.of(new New("minecraft:max_health", "attribute.name.max_health", 0)));
        fields.put("BIOME", List.of(new New("minecraft:plains", "biome.minecraft.plains", 0), new New("terra:ash_fields", null, 0)));
        return new RegistryService(new RegistryReader(fields::get), language(TEXTS));
    }

    static List<String> ids(List<RegistryEntry> list) { return list.stream().map(RegistryEntry::id).toList(); }

    @Test
    void givenPaper1206Shape_whenListed_thenEntriesKeysNamesAndFiltersFollowTheServer() {
        RegistryService s = shape1206();
        assertEquals(List.of("minecraft:apple", "minecraft:diamond_sword", "minecraft:stone", "minecraft:zombie_spawn_egg"), ids(s.list(RegistryKind.ITEM)),
                "air, legacy and non-items are left out, sorted by name");
        RegistryEntry stone = s.get(RegistryKind.ITEM, "stone").orElseThrow();
        assertEquals("block.minecraft.stone", stone.translationKey(), "block items use the block key");
        assertEquals("Stone", stone.name());
        RegistryEntry egg = s.get(RegistryKind.ITEM, "minecraft:zombie_spawn_egg").orElseThrow();
        assertNull(egg.translationKey(), "a key the server has no text for is not used");
        assertEquals("Zombie Spawn Egg", egg.name(), "then the name is made from the id");
        assertEquals("effect.minecraft.speed", s.get(RegistryKind.EFFECT, "speed").orElseThrow().translationKey());
        assertEquals(5, s.get(RegistryKind.ENCHANTMENT, "sharpness").orElseThrow().maxLevel());
        assertEquals(List.of("minecraft:zombie"), ids(s.list(RegistryKind.ENTITY_TYPE)), "players and unspawnable types are left out");
        assertEquals("minecraft:zombie_spawn_egg", s.list(RegistryKind.ENTITY_TYPE).getFirst().icon(), "spawn egg icon where the server has one");
        RegistryEntry health = s.list(RegistryKind.ATTRIBUTE).getFirst();
        assertEquals("attribute.name.generic.max_health", health.translationKey(), "1.20.6 attribute ids carry generic.");
        assertEquals("Max Health", health.name());
        assertEquals(List.of("minecraft:plains"), ids(s.list(RegistryKind.BIOME)), "the 1.20.6 placeholder biome CUSTOM is left out");
        assertEquals("minecraft:grass_block", s.list(RegistryKind.BIOME).getFirst().icon());
        assertEquals(3, s.translated(RegistryKind.ITEM), "all but the egg translate");
    }

    @Test
    void givenPaper26Shape_whenListed_thenTheSecondFieldNamePaperKeysAndDatapackEntriesWork() {
        RegistryService s = shape26();
        assertEquals(List.of("minecraft:slowness", "minecraft:speed"), ids(s.list(RegistryKind.EFFECT)), "read from MOB_EFFECT when EFFECT is missing");
        assertEquals("effect.minecraft.slowness", s.get(RegistryKind.EFFECT, "minecraft:slowness").orElseThrow().translationKey(), "Paper translationKey()");
        assertEquals("attribute.name.max_health", s.list(RegistryKind.ATTRIBUTE).getFirst().translationKey(), "26.x attribute ids without generic.");
        RegistryEntry soulbound = s.get(RegistryKind.ENCHANTMENT, "mypack:soulbound").orElseThrow();
        assertNull(soulbound.translationKey(), "a datapack enchantment without a server text");
        assertEquals("Soulbound", soulbound.name());
        RegistryEntry ash = s.get(RegistryKind.BIOME, "terra:ash_fields").orElseThrow();
        assertEquals("Ash Fields", ash.name());
        assertEquals("terra:ash_fields", ash.shortId(), "other namespaces keep their prefix");
        assertTrue(s.list(RegistryKind.ITEM).isEmpty(), "a registry the server lacks is empty, not an error");
    }

    @Test
    void givenEntries_whenSearched_thenExactIdThenPrefixThenWordThenAnywhere() {
        Function<String, RegistryEntry> item = id -> RegistryCatalog.entry(RegistryKind.ITEM, new RegistryCatalog.Raw("minecraft:" + id, null, 0),
                VanillaLanguage.NONE, x -> true);
        List<RegistryEntry> all = List.of(item.apply("diamond_sword"), item.apply("stone_sword"), item.apply("diamond"), item.apply("swordfish_bucket"),
                item.apply("password_book"));
        assertEquals(List.of("minecraft:diamond", "minecraft:diamond_sword"), ids(RegistryCatalog.search(all, "diamond", 0)), "exact id first");
        assertEquals(List.of("minecraft:swordfish_bucket", "minecraft:diamond_sword", "minecraft:stone_sword", "minecraft:password_book"),
                ids(RegistryCatalog.search(all, "sword", 0)), "prefix, then word start, then anywhere");
        assertEquals(List.of("minecraft:diamond_sword"), ids(RegistryCatalog.search(all, "minecraft:diamond_sword", 0)), "full ids work");
        assertEquals(List.of("minecraft:diamond_sword"), ids(RegistryCatalog.search(all, "Diamond Sword", 0)), "English names work");
        assertEquals(2, RegistryCatalog.search(all, "", 2).size(), "blank: all, limited");
        assertTrue(RegistryCatalog.search(all, "Schwert", 0).isEmpty(), "no shipped translations: other languages find nothing");
    }

    @Test
    void givenIdsWithoutServerText_whenNamed_thenTheNameComesFromTheIdOnly() {
        assertEquals("Max Health", RegistryCatalog.nameFromId("minecraft:generic.max_health"));
        assertEquals("Diamond Sword", RegistryCatalog.nameFromId("diamond_sword"));
        assertEquals("Ash Fields", RegistryCatalog.nameFromId("terra:nether/ash_fields"));
        assertEquals(List.of("item.minecraft.x", "block.minecraft.x"), RegistryCatalog.keys(RegistryKind.ITEM, new RegistryCatalog.Raw("minecraft:x", null, 0)));
        assertEquals(List.of("biome.terra.ash"), RegistryCatalog.keys(RegistryKind.BIOME, new RegistryCatalog.Raw("terra:ash", null, 0)));
        assertEquals("water_bucket", RegistryCatalog.biomeIcon("warm_ocean"));
        assertEquals("grass_block", RegistryCatalog.biomeIcon("meadow"));
    }
}
