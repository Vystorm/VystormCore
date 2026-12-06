package Vystorm.vystorm_core.packet.looks;

import java.util.Optional;
import java.util.function.BiFunction;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import Vystorm.vystorm_core.packet.internal.looks.LookRuntime;
/** Reserved block looks, accessed through api.packages().blockLooks(). Server thread. */
public final class BlockLooks {
    private BlockLooks() {}
    /** Exact vanilla state, or null when unavailable. No pool reservation or pack model. */
    public static BlockLook fixed(Plugin owner, String key, BlockData shown) { return LookRuntime.get().fixed(owner, key, shown); }
    /** Server-thread pickers run in registration order until one supplies an item. */
    public static void onPick(Plugin owner, BiFunction<Player, Block, ItemStack> picker) { LookRuntime.get().onPick(owner, picker); }
    public static Optional<BlockLook> claim(Plugin owner, String key, LookFamily family, String modelId) { return LookRuntime.get().claim(owner, key, family, modelId); }
    public static void release(Plugin owner, String key) { LookRuntime.get().release(owner, key); }
    public static Optional<BlockLook> look(String key) { return LookRuntime.get().look(key); }
    public static int free(LookFamily family) { return LookRuntime.get().free(family); }
    public static void source(Plugin owner, LookSource source) { LookRuntime.get().source(owner, source); }

    /**
     * Claims a shaped look (slab, stairs or wall) with one texture on every face. {@code real} is the plugin's real
     * server block of that shape (for example {@code STONE_STAIRS}); only cells a {@link LookSource} marks whose real
     * block is a state of {@code real} are shown with the look, each orientation as the carrier state with the same
     * properties. Core writes the blockstate and the models into its pack. Empty when no carrier of the shape is free.
     *
     * @since 0.82.0
     */
    public static Optional<ShapedLook> claimShaped(Plugin owner, String key, LookShape shape, Material real, String texture) {
        return LookRuntime.get().claimShaped(owner, key, shape, real, texture, texture, texture);
    }
    /** {@link #claimShaped(Plugin, String, LookShape, Material, String)} with own side, top and bottom textures. @since 0.82.0 */
    public static Optional<ShapedLook> claimShaped(Plugin owner, String key, LookShape shape, Material real, String side, String top, String bottom) {
        return LookRuntime.get().claimShaped(owner, key, shape, real, side, top, bottom);
    }
    /** Free carrier types of a shape (each holds one shaped look). @since 0.82.0 */
    public static int free(LookShape shape) { return LookRuntime.get().free(shape); }
    /**
     * What players without Core's resource pack see instead of this claimed look (instead of the reserved carrier). A
     * shaped look keeps the real block's properties on {@code shown} (for example granite stairs facing the same way);
     * a full look shows the default state of {@code shown}. Null shows the real block (the default).
     *
     * @since 0.82.0
     */
    public static void fallback(Plugin owner, String key, Material shown) { LookRuntime.get().fallback(owner, key, shown == null ? null : shown.createBlockData()); }
    /** Exact state for players without the pack (shaped looks use its block type with the real block's properties). @since 0.82.0 */
    public static void fallback(Plugin owner, String key, BlockData shown) { LookRuntime.get().fallback(owner, key, shown); }
    /** Whether this player's client shows the custom looks (Core's pack with the look models loaded). @since 0.82.0 */
    public static boolean shows(Player viewer) { return LookRuntime.get().shows(viewer); }
}
