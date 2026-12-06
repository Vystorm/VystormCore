package Vystorm.vystorm_core.model;

import java.io.File;
import java.io.Reader;
import java.util.Optional;
import java.util.Set;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;

/**
 * Manager view of {@link Models}, reached through {@code api.mobs().models()}. Every method has a default body that
 * delegates to the static method of the same name.
 *
 * @since 0.75.0
 */
public interface ModelsInterface {
    /** The delegating default. Plugins use {@code api.mobs().models()}. */
    ModelsInterface DEFAULT = new ModelsInterface() {};

    /** See {@link Models#load}. */
    default void load(Plugin owner, String id, Reader bbmodel) { Models.load(owner, id, bbmodel); }

    /** See {@link Models#loadFolder}. */
    default int loadFolder(Plugin owner, File folder) { return Models.loadFolder(owner, folder); }

    /** See {@link Models#apply}. */
    default Optional<ModelHandle> apply(LivingEntity hitbox, String id, ModelOptions options) { return Models.apply(hitbox, id, options); }

    /** See {@link Models#of}. */
    default Optional<ModelHandle> of(Entity entity) { return Models.of(entity); }

    /** See {@link Models#ids}. */
    default Set<String> ids() { return Models.ids(); }

    /** See {@link Models#model}. */
    default Optional<BakedModel> model(String id) { return Models.model(id); }

    /** See {@link Models#runtime}. */
    default ModelRuntime runtime() { return Models.runtime(); }

    /** See {@link Models#backend}. */
    default ModelBackend backend() { return Models.backend(); }

    /** See {@link Models#unregisterAll}. */
    default void unregisterAll(Plugin owner) { Models.unregisterAll(owner); }
}
