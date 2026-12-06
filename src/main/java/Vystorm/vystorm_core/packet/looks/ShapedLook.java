package Vystorm.vystorm_core.packet.looks;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

/**
 * A claimed shaped look (see {@link LookShape}). {@code look} is what a {@link LookSource} returns for its cells;
 * {@code real} is the plugin's real server block (only its states are shown with the look), {@code carrier} the
 * reserved vanilla block type, e.g. {@code minecraft:waxed_cut_copper_stairs}.
 *
 * @since 0.82.0
 */
public record ShapedLook(BlockLook look, LookShape shape, Material real, String carrier) {
    /** Carrier state string with the properties of a real state, e.g. for mining speed predictions. */
    public static String shownState(String carrier, String realState) {
        int open = realState.indexOf('[');
        return open < 0 ? carrier : carrier + realState.substring(open);
    }

    /** The state a client with the pack believes this real block is (server thread). */
    public BlockData shown(BlockData realState) {
        return Bukkit.createBlockData(shownState(carrier, realState.getAsString()));
    }
}
