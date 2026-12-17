package Vystorm.vystorm_core.offer;

/**
 * Marks a made-up {@code BlockBreakEvent} that a plugin fires only to ask protection plugins and to inform block
 * loggers, BEFORE it removes (or resets) the block itself: timber, one-click harvest. The plugin reports the work that
 * really happened afterwards with a {@link GatherEvent}. Plugins that reward work (Skills XP, quest objectives) skip
 * a break event that is a {@code GatherProbe}, so every block counts exactly once and a refused or cancelled fell
 * counts nothing.
 *
 * <pre>{@code
 * final class TreeProbe extends BlockBreakEvent implements GatherProbe { ... }
 * }</pre>
 *
 * <p>A plugin that runs with older Core versions too creates its marked event class only when
 * {@code CoreApi.has(CoreApi.Capability.GATHER_EVENT)}; without the marker the break event itself counts, as before.
 *
 * @since 0.88.2
 */
public interface GatherProbe {}
