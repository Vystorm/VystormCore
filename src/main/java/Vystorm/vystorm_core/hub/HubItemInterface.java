package Vystorm.vystorm_core.hub;

import Vystorm.vystorm_core.hub.internal.HubItemSuppression;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Manager part available through {@code api.gui().hub().item()}: the hub compass Core keeps in a hotbar slot.
 * A plugin that needs the whole hotbar (a build mode, a set-up bar) suppresses the compass for one player and releases
 * it afterwards. Suppressions are counted per owner plugin, so nested calls need the same number of releases; they end
 * when the player quits or the owner plugin is disabled. All calls run on the server thread.
 */
public interface HubItemInterface {
    HubItemInterface DEFAULT = new HubItemInterface() {};

    /** Removes the compass from this player's inventory and keeps Core from inserting it until released. */
    default void suppress(Plugin owner, Player player) {
        HubItemSuppression.get().suppress(owner, player);
    }

    /** Ends one suppression of this owner; the compass returns per the player's setting when none is left. */
    default void release(Plugin owner, Player player) {
        HubItemSuppression.get().release(owner, player);
    }

    /** Ends every suppression this owner holds for any player. */
    default void releaseAll(Plugin owner) {
        HubItemSuppression.get().releaseAll(owner);
    }

    /** True while any plugin suppresses the compass for this player. */
    default boolean suppressed(Player player) {
        return HubItemSuppression.get().suppressed(player);
    }
}
