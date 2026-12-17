package Vystorm.vystorm_core.offer;

import java.util.Set;

/**
 * Offered by plugins that fire {@link GatherEvent}s, so {@code /vadmin links} can show which plugins feed Skills
 * and quests. Listening to the event itself does not need this contract.
 *
 * @since 0.88.2
 */
public interface GatherSource {
    /** The contract {@code vystorm:gather}. */
    Contract<GatherSource> CONTRACT = Contract.of("vystorm:gather", GatherSource.class, new GatherSource() {});

    /** The kinds of gathering this plugin reports. */
    default Set<GatherEvent.Kind> kinds() { return Set.of(); }
}
