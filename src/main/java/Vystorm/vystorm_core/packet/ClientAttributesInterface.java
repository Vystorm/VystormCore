package Vystorm.vystorm_core.packet;

import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Manager part for client-only attributes. Server thread only. @since 0.79.0 */
public interface ClientAttributesInterface {
    ClientAttributesInterface DEFAULT = new ClientAttributesInterface() {};

    default boolean supported() { return ClientAttributes.supported(); }
    default void set(Player p, Attribute attribute, double value) { ClientAttributes.set(p, attribute, value); }
    default void set(Plugin owner, Player p, Attribute attribute, double value) { ClientAttributes.set(owner, p, attribute, value); }
    default void clear(Player p, Attribute attribute) { ClientAttributes.clear(p, attribute); }
    default void clearAll(Plugin owner) { ClientAttributes.clearAll(owner); }
}
