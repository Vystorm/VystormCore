package Vystorm.vystorm_core._coreMethods.eventRegulator;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

/**
 * Asks every protection plugin (Vystorm plugins in {@link EventStage#PROTECT}, and WorldGuard, GriefPrevention, Towny,
 * Lands ... through plain Bukkit) whether a player may break, place or use something, before a plugin does it for him
 * (a command, a menu button, a machine, a tool that changes many blocks). Reached through {@code api.priority().probe()}.
 * <p>
 * Each method fires one {@link ProtectionProbe} event and returns the answer. Nothing in the world changes, nothing
 * drops, Core's features in the later stages do not run, and loggers never see the probe (see {@link ProtectionProbe}).
 * Plugins that do not use Core and act on these events before {@code HIGHEST} without checking may still react to the
 * probe; plugins that act on them should skip {@link #isProbe(Event) probes}.
 * <p>
 * <b>Server thread</b> (on Folia the thread that owns the block or entity). A {@code null} argument answers {@code false}
 * without an event. An own implementation of the owning manager may return a replacement (tests: {@code
 * EventStageTesting.priority().probe()} answers through the detached stages).
 *
 * @since 0.91.0
 */
public interface ProtectionProbeInterface {
    /** The default: fires the probe through Bukkit. Plugins use {@code api.priority().probe()}. */
    ProtectionProbeInterface DEFAULT = new ProtectionProbeInterface() {};

    /** Whether {@code player} may break {@code block}. */
    default boolean mayBreak(Player player, Block block) { return Vystorm.vystorm_core._coreMethods.eventRegulator.internal.ProtectionProbes.bukkit().mayBreak(player, block); }

    /** Whether {@code player} may place {@code material} at {@code block} (the block that would be replaced). */
    default boolean mayPlace(Player player, Block block, Material material) { return Vystorm.vystorm_core._coreMethods.eventRegulator.internal.ProtectionProbes.bukkit().mayPlace(player, block, material); }

    /** Whether {@code player} may place a block with this data at {@code block}. */
    default boolean mayPlace(Player player, Block block, BlockData data) { return Vystorm.vystorm_core._coreMethods.eventRegulator.internal.ProtectionProbes.bukkit().mayPlace(player, block, data == null ? null : data.getMaterial()); }

    /** Whether {@code player} may use {@code block} (a right click with an empty hand: doors, chests, buttons). */
    default boolean mayInteract(Player player, Block block) { return Vystorm.vystorm_core._coreMethods.eventRegulator.internal.ProtectionProbes.bukkit().mayInteract(player, block); }

    /** Whether {@code player} may use {@code entity} (a right click: item frames, paintings, villagers, armor stands). */
    default boolean mayInteract(Player player, Entity entity) { return Vystorm.vystorm_core._coreMethods.eventRegulator.internal.ProtectionProbes.bukkit().mayInteract(player, entity); }

    /** Whether {@code event} is a probe and not a real action (same as {@code event instanceof ProtectionProbe}). */
    default boolean isProbe(Event event) { return event instanceof ProtectionProbe; }
}
