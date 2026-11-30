package Vystorm.vystorm_core.region;

import java.util.List;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The features plugins offer as area flags ({@code api.area().flags()}). A plugin registers each place-bound feature
 * as an {@link AreaFlag} and asks it where the feature acts; a protection plugin lists the flags in its menu, stores a
 * state per area and answers through a {@link Resolver}, or simply publishes regions that carry the flag's
 * {@link AreaFlag#key() key} in {@code Region.flags()}.
 *
 * <p>How an ask is answered: every resolver is asked first; a deny from any of them wins, otherwise an allow from any
 * of them stands. When no resolver has an opinion, the regions at the place count, highest priority first (the
 * regions of plugins that registered a resolver are skipped, their resolver answered for them). When nothing sets the
 * flag it is allowed. Asks run on the calling thread; call them on the server thread.
 *
 * <p>Capability {@code area-flags}.
 *
 * @since 0.74.0
 */
public interface AreaFlags {
    /**
     * Registers a flag, or replaces the one with the same id of the same plugin (a reload). The flags of a plugin are
     * removed when it is disabled. Server thread.
     *
     * @param id          lower case letters, digits and {@code -}, at most 40 characters, unique inside the plugin
     * @param label       the readable name, plain text or {@code lang.ref(..)} of the plugin
     * @param description one sentence for the menu, plain text or {@code lang.ref(..)}; may be null
     */
    AreaFlag register(Plugin owner, String id, AreaFlag.Kind kind, String label, String description);

    /** Every registered flag, sorted by plugin name, inside a plugin in the order of registration. */
    List<AreaFlag> all();

    /** The flags of one plugin (name as in plugin.yml, case does not matter), in the order of registration. */
    List<AreaFlag> of(String plugin);

    /** A flag by its {@link AreaFlag#key() key}. */
    Optional<AreaFlag> get(String key);

    /** Counts up with every registration and removal, for menus that cache the list. */
    long revision();

    /**
     * Registers the answer of a protection plugin until the returned handle is closed or {@code owner} is disabled.
     * While it is registered, the flags in the owner's own regions are not read by Core: the resolver answers for
     * them.
     *
     * @return closing it unregisters the resolver
     */
    AutoCloseable resolver(Plugin owner, Resolver resolver);

    /** The answer of a protection plugin for one flag at one place. */
    @FunctionalInterface
    interface Resolver {
        /**
         * @param player the player who acts, or null for an ask about everyone (always null for
         *               {@link AreaFlag.Kind#WORLD} flags)
         * @return true to allow, false to deny, null when no area of this plugin sets the flag here
         */
        Boolean allowed(AreaFlag flag, Player player, Location at);
    }

    /** The shared flags of this server. */
    static AreaFlags instance() { return AreaFlagRegistry.shared(); }
}
