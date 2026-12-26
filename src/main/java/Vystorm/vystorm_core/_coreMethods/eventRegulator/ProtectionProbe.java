package Vystorm.vystorm_core._coreMethods.eventRegulator;

import org.bukkit.event.Event;

/**
 * Marks the test events of {@link ProtectionProbeInterface}: a break, place or click that Core fires only to ask the
 * protection plugins whether the player may do it. Nothing happens in the world. Listeners that act on real breaks,
 * placements or clicks skip it with {@code event instanceof ProtectionProbe} (or {@code api.priority().probe().isProbe(event)}).
 * <p>
 * The events are subclasses of {@code BlockBreakEvent}, {@code BlockPlaceEvent}, {@code PlayerInteractEvent} (right
 * click on a block, empty hand) and {@code PlayerInteractEntityEvent}, so every listener of those events sees them.
 * Core's staged handlers run only in {@link EventStage#PROTECT}. After the last {@code HIGHEST} listener the probe is
 * sealed: the answer is recorded and the event is cancelled, so the listeners that skip cancelled events (loggers such
 * as CoreProtect at {@code MONITOR}, rewards, statistics) never see it. A cancel after the seal still counts as a denial;
 * un-cancelling after the seal is ignored.
 *
 * @since 0.91.0
 */
public interface ProtectionProbe {
    /** What the probe asks. */
    enum Kind { BREAK, PLACE, INTERACT_BLOCK, INTERACT_ENTITY }

    /** What the probe asks. */
    Kind probeKind();

    /** True while nobody denied the action; after the seal the final answer. */
    boolean allowed();

    /** Whether {@code event} is a probe and not a real action. */
    static boolean is(Event event) { return event instanceof ProtectionProbe; }
}
