package Vystorm.vystorm_core.compat.registry;

import java.util.Objects;

/**
 * One entry of a vanilla registry as this server has it (0.74.0). A value; nothing here was copied from the game's
 * language files: {@code name} is what the server itself renders for {@code translationKey} in English (the server
 * jar carries the English names), or a name made from the id when the server has none (datapack entries).
 *
 * @param kind           the registry
 * @param id             the namespaced id ({@code minecraft:diamond_sword}, {@code minecraft:speed})
 * @param name           the English name for search and fallbacks ({@code Diamond Sword})
 * @param translationKey the key the client translates in the player's language ({@code item.minecraft.diamond_sword}),
 *                       or null when the server knows no name for the entry
 * @param icon           an item id that stands for the entry in menus ({@code minecraft:potion} for effects)
 * @param maxLevel       enchantments: the highest normal level; effects: 0 (any level); others 0
 * @since 0.74.0
 */
public record RegistryEntry(RegistryKind kind, String id, String name, String translationKey, String icon, int maxLevel) {
    public RegistryEntry {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(icon, "icon");
    }

    /** The id without {@code minecraft:} ({@code diamond_sword}); other namespaces stay. */
    public String shortId() { return id.startsWith("minecraft:") ? id.substring(10) : id; }

    /** Whether the client can show this entry in the player's own language. */
    public boolean translatable() { return translationKey != null; }
}
