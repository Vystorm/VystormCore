package Vystorm.vystorm_core.screen.menus;

import java.util.Collection;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.permissions.Permissible;
import org.bukkit.permissions.PermissionAttachmentInfo;

/**
 * The permission check of the command menus. A plain node is {@link Permissible#hasPermission}; a node ending in
 * {@link CommandAction#ANY_BELOW} ({@code libsdisguises.disguise.**}) is true when the player was granted any node
 * below that prefix ({@code libsdisguises.disguise.zombie}), because plugins like Lib's Disguises check one node per
 * type and a menu cannot ask for all of them.
 */
final class Permissions {
    private Permissions() {}

    static Predicate<String> of(Permissible player) {
        return of(player::hasPermission, () -> granted(player));
    }

    /** Pure form for tests: {@code has} answers plain nodes, {@code granted} lists the nodes set to true. */
    static Predicate<String> of(Predicate<String> has, Supplier<Collection<String>> granted) {
        return node -> {
            if (!node.endsWith(CommandAction.ANY_BELOW)) return has.test(node);
            String prefix = node.substring(0, node.length() - 2);   // keeps the dot: "libsdisguises.disguise."
            for (String grantedNode : granted.get()) if (grantedNode.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) return true;
            return false;
        };
    }

    private static Collection<String> granted(Permissible player) {
        return player.getEffectivePermissions().stream().filter(PermissionAttachmentInfo::getValue).map(PermissionAttachmentInfo::getPermission).toList();
    }
}
