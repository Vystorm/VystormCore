package Vystorm.vystorm_core.packet.looks;

import java.util.Optional;
import java.util.function.BiFunction;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Reserved block looks, accessed through api.packages().blockLooks(). Server thread. */
public interface BlockLooksInterface {
    BlockLooksInterface DEFAULT = new BlockLooksInterface() {};
    /** Exact vanilla state, or null when unavailable. No pool reservation or pack model. */
    default BlockLook fixed(Plugin owner, String key, BlockData shown) { return BlockLooks.fixed(owner, key, shown); }
    /** Server-thread pickers run in registration order until one supplies an item. */
    default void onPick(Plugin owner, BiFunction<Player, Block, ItemStack> picker) { BlockLooks.onPick(owner, picker); }
    default Optional<BlockLook> claim(Plugin owner, String key, LookFamily family, String modelId) { return BlockLooks.claim(owner, key, family, modelId); }
    default void release(Plugin owner, String key) { BlockLooks.release(owner, key); }
    default Optional<BlockLook> look(String key) { return BlockLooks.look(key); }
    default int free(LookFamily family) { return BlockLooks.free(family); }
    default void source(Plugin owner, LookSource source) { BlockLooks.source(owner, source); }
    /** @see BlockLooks#claimShaped(Plugin, String, LookShape, Material, String) @since 0.82.0 */
    default Optional<ShapedLook> claimShaped(Plugin owner, String key, LookShape shape, Material real, String texture) {
        return BlockLooks.claimShaped(owner, key, shape, real, texture);
    }
    /** @see BlockLooks#claimShaped(Plugin, String, LookShape, Material, String, String, String) @since 0.82.0 */
    default Optional<ShapedLook> claimShaped(Plugin owner, String key, LookShape shape, Material real, String side, String top, String bottom) {
        return BlockLooks.claimShaped(owner, key, shape, real, side, top, bottom);
    }
    /** @see BlockLooks#free(LookShape) @since 0.82.0 */
    default int free(LookShape shape) { return BlockLooks.free(shape); }
    /** @see BlockLooks#fallback(Plugin, String, Material) @since 0.82.0 */
    default void fallback(Plugin owner, String key, Material shown) { BlockLooks.fallback(owner, key, shown); }
    /** @see BlockLooks#fallback(Plugin, String, BlockData) @since 0.82.0 */
    default void fallback(Plugin owner, String key, BlockData shown) { BlockLooks.fallback(owner, key, shown); }
    /** @see BlockLooks#shows(Player) @since 0.82.0 */
    default boolean shows(Player viewer) { return BlockLooks.shows(viewer); }
}
