package Vystorm.vystorm_core.compat.registry;

/**
 * The vanilla registries Core lists with names ({@code api.compat().registries()}). Each has the translation key prefix
 * the game uses for its names and the Bukkit {@code Registry} fields it is read from (the first one this server has).
 *
 * @since 0.74.0
 */
public enum RegistryKind {
    /** Every item (not air, not legacy). Names: {@code item.minecraft.x} or, for block items, {@code block.minecraft.x}. */
    ITEM("item", "MATERIAL"),
    /** Potion effects ({@code effect.minecraft.speed}). */
    EFFECT("effect", "EFFECT", "MOB_EFFECT"),
    /** Enchantments, data-driven ones included on 26.x ({@code enchantment.minecraft.sharpness}). */
    ENCHANTMENT("enchantment", "ENCHANTMENT"),
    /** Entity types that can be spawned ({@code entity.minecraft.zombie}). */
    ENTITY_TYPE("entity", "ENTITY_TYPE"),
    /** Biomes, data-driven ones included ({@code biome.minecraft.plains}). */
    BIOME("biome", "BIOME"),
    /** Attributes ({@code attribute.name.max_health}; 1.20.6: {@code attribute.name.generic.max_health}). */
    ATTRIBUTE("attribute.name", "ATTRIBUTE");

    private final String keyPrefix;
    private final String[] fields;

    RegistryKind(String keyPrefix, String... fields) {
        this.keyPrefix = keyPrefix;
        this.fields = fields;
    }

    /** First part of the game's translation key ({@code effect}, {@code attribute.name}). */
    public String keyPrefix() { return keyPrefix; }

    /** Names of the {@code org.bukkit.Registry} fields this kind is read from, in the order they are tried. */
    public String[] registryFields() { return fields.clone(); }
}
