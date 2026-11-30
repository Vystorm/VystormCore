package Vystorm.vystorm_core.compat.registry;

import Vystorm.vystorm_core.compat.registry.internal.RegistryService;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.text.Component;

/**
 * Vanilla registry lists with names, reached through {@code api.compat().registries()} (0.74.0, capability
 * {@code registry-picker}): items, effects, enchantments, entity types, biomes and attributes as this server has them
 * (data-driven and datapack entries included), each with its id, an English name for search, the translation key the
 * client shows in the player's language, and a menu icon.
 * <p>
 * Read from the server's own registries at runtime on Paper 1.20.6, Spigot 26.x and Paper/Purpur 26.x (by reflection:
 * the registry fields and element types differ between versions). The English names are what the server renders for
 * the keys from the language table in its own jar; Core ships none of the game's texts. A search therefore matches the
 * English name and the id only ({@code "sword"}, {@code "diamond_sword"}, {@code "minecraft:speed"}); show
 * {@link #name(RegistryEntry)} in menus so the player reads the name in their own language.
 * <p>
 * Lists are read once on first use (call on the server thread the first time) and kept; {@link #refresh()} reads them
 * again (after a datapack reload).
 *
 * @since 0.74.0
 */
public interface RegistryListsInterface {
    RegistryListsInterface DEFAULT = new RegistryListsInterface() {};

    /** All entries of a registry, sorted by English name. */
    default List<RegistryEntry> list(RegistryKind kind) { return RegistryService.get().list(kind); }

    /** One entry by id ({@code minecraft:speed} or {@code speed}). */
    default Optional<RegistryEntry> get(RegistryKind kind, String id) { return RegistryService.get().get(kind, id); }

    /**
     * Entries whose English name or id match {@code query}, best first (exact id, name or id starting with it, a word
     * starting with it, then anywhere); a blank query gives all. {@code limit} &lt;= 0: no limit.
     */
    default List<RegistryEntry> search(RegistryKind kind, String query, int limit) { return RegistryService.get().search(kind, query, limit); }

    /**
     * The entry's name as a component the client translates into the player's language
     * ({@code Component.translatable(key, englishName)}), or the plain English name when the server knows no key.
     * Use it in chat, dialogs, item names and text displays.
     */
    default Component name(RegistryEntry entry) {
        return entry.translationKey() == null ? Component.text(entry.name()) : Component.translatable(entry.translationKey(), entry.name());
    }

    /** Reads every list again on next use. */
    default void refresh() { RegistryService.get().refresh(); }
}
