package Vystorm.vystorm_core.region;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * One feature of a plugin that a protection plugin can allow or deny per area ({@code api.area().flags()}). The plugin
 * registers it once and asks it where the feature acts:
 *
 * <pre>{@code
 * AreaFlag boost = core.area().flags().register(this, "boost-rails", AreaFlag.Kind.WORLD, lang.ref("flag.boost"), lang.ref("flag.boost-desc"));
 * if (!boost.allowed(cart.getLocation())) return;
 * }</pre>
 *
 * <p>Nothing denies a flag until a protection plugin sets it: without one every flag is allowed everywhere. The
 * plugin's own switch in its config stays the first check; a flag can only switch a feature off in an area, never on
 * where the plugin has it off.
 *
 * @since 0.74.0
 */
public final class AreaFlag {
    /** Who the flag is about. */
    public enum Kind {
        /** Something a player does: a protection plugin may answer per player (members, groups, single players). */
        PLAYER,
        /** Something that happens in the world without a player: one answer per place. */
        WORLD
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

    private final AreaFlagRegistry registry;
    private final String plugin, id, key, label, description;
    private final Kind kind;

    AreaFlag(AreaFlagRegistry registry, String plugin, String id, Kind kind, String label, String description) {
        if (plugin == null || plugin.isBlank()) throw new IllegalArgumentException("plugin name missing");
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("flag id must match " + ID.pattern() + ": " + id);
        this.registry = registry;
        this.plugin = plugin;
        this.id = id;
        this.key = key(plugin, id);
        this.kind = Objects.requireNonNull(kind, "kind");
        this.label = label == null || label.isBlank() ? id : label;
        this.description = description == null ? "" : description;
    }

    /** The key of a flag: the plugin's name in lower case, a dot and the id. */
    public static String key(String plugin, String id) { return plugin.toLowerCase(Locale.ROOT) + "." + id; }

    /** The name of the plugin that registered the flag. */
    public String plugin() { return plugin; }

    /** The id inside the plugin, for example {@code boost-rails}. */
    public String id() { return id; }

    /** The name in region flags and in a protection plugin's files: {@code <plugin in lower case>.<id>}. */
    public String key() { return key; }

    public Kind kind() { return kind; }

    /** The readable name: plain text or a lang reference ({@code lang.ref(..)}) of the registering plugin. */
    public String label() { return label; }

    /** One sentence for the menu, plain text or a lang reference; may be empty. */
    public String description() { return description; }

    /** Is the feature allowed at this place for everyone? Null or a place without a world counts as allowed. */
    public boolean allowed(Location at) { return registry.allowed(this, null, at); }

    /**
     * Is the feature allowed for this player at this place? A protection plugin may answer for the player (member,
     * group, bypass). For a {@link Kind#WORLD} flag and for a null player this is {@link #allowed(Location)}.
     */
    public boolean allowed(Player player, Location at) { return registry.allowed(this, kind == Kind.PLAYER ? player : null, at); }

    /**
     * Only an explicit answer for this place, for everyone: {@code Optional.of(false)} when a resolver or a region
     * denies the flag, {@code Optional.of(true)} when one allows it, empty when nothing sets it (where
     * {@link #allowed(Location)} answers true by default). For features that only run where an admin switched them on,
     * such as a boss arena. Same resolution order as {@link #allowed(Location)}.
     *
     * @since 0.75.0
     */
    public java.util.Optional<Boolean> explicit(Location at) { return registry.explicit(this, at); }

    /** {@link #allowed(Player, Location)} at the player's own place. */
    public boolean allowed(Player player) { return player == null || allowed(player, player.getLocation()); }

    /**
     * {@link #allowed(Player, Location)}, and when it is denied the player gets Core's short notice in the action bar
     * ("... is switched off in this area"), at most once every three seconds.
     */
    public boolean allowedOrTell(Player player, Location at) {
        if (allowed(player, at)) return true;
        if (player != null) registry.tell(player, this);
        return false;
    }

    @Override public String toString() { return key; }
}
