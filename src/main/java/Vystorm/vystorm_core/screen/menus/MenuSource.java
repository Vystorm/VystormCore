package Vystorm.vystorm_core.screen.menus;

import java.util.List;
import java.util.Optional;
import org.bukkit.entity.Player;

/**
 * Live options of a LIST value in a command menu (since 0.90.0): homes, warps, regions, groups ... An add-on passes
 * its sources by name with {@code api.gui().screens().commandMenu(addon, menu, sources)}; a {@code Param.list(id,
 * "homes")} then asks the source {@code "homes"}. Core has {@code worlds} and {@code mobs} built in.
 *
 * <p>Empty means "not available here" (the target is missing, its API changed, or it failed): the menu then lets the
 * player type the value instead. Exceptions and linkage errors are caught by Core and count as empty, so a source may
 * call the target plugin's API directly. Server thread; Core caps lists at 200 entries.
 */
@FunctionalInterface
public interface MenuSource {
    /** The options for this player, or empty when the source is not available. */
    Optional<List<String>> values(Player player);

    /** How a value is shown (an NPC id as "#12 Bob"); the value itself by default. */
    default String label(String value) { return value; }

    /** A source with a fixed list (mcMMO skills, Towny toggles). */
    static MenuSource of(List<String> values) {
        List<String> copy = List.copyOf(values);
        return player -> Optional.of(copy);
    }
}
