package Vystorm.vystorm_core.screen;

import org.bukkit.plugin.Plugin;

/**
 * Manager view of {@link Dock}, reached through {@code api.gui().dock()}.
 * <p>
 * Every method has a default body that delegates to the static method of the same name, so behaviour, thread rules
 * and failure handling are the ones documented on {@link Dock}.
 *
 * @since 0.82.0
 */
public interface DockInterface {
    /** The delegating default. Plugins use {@code api.gui().dock()}. */
    DockInterface DEFAULT = new DockInterface() {};

    /** See {@link Dock#of}. */
    default Dock of(Plugin owner) { return Dock.of(owner); }
}
