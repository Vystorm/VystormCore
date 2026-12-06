package Vystorm.vystorm_core.item.look;

import java.util.Optional;
import java.util.Set;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Manager view of {@link Looks}, reached through {@code api.items().looks()}. Every method has a default body that
 * delegates to the static method of the same name.
 *
 * @since 0.75.0
 */
public interface LooksInterface {
    /** The delegating default. Plugins use {@code api.items().looks()}. */
    LooksInterface DEFAULT = new LooksInterface() {};

    /** See {@link Looks#register}. */
    default void register(Plugin owner, LookSpec spec) { Looks.register(owner, spec); }

    /** See {@link Looks#apply}. */
    default ItemStack apply(ItemStack item, String key) { return Looks.apply(item, key); }

    /** See {@link Looks#lookOf}. */
    default Optional<String> lookOf(ItemStack item) { return Looks.lookOf(item); }

    /** See {@link Looks#get}. */
    default Optional<LookSpec> get(String key) { return Looks.get(key); }

    /** See {@link Looks#keys}. */
    default Set<String> keys() { return Looks.keys(); }

    /** See {@link Looks#mode}. */
    default Looks.Mode mode() { return Looks.mode(); }

    /** See {@link Looks#unregisterAll}. */
    default void unregisterAll(Plugin owner) { Looks.unregisterAll(owner); }
}
