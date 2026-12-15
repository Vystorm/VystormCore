package Vystorm.vystorm_core.handoff;

/**
 * Why a section's {@link HandoffSection.LoadHandler} is called.
 *
 * @since 0.88.0
 */
public enum LoadSource {
    /** Hand-off is off on this server: load the player from your own local storage. The data argument is null. */
    LOCAL,
    /** The shared database has no row for this section yet (first join in the network). The data argument is null. */
    FIRST_JOIN,
    /** The row the last owning server saved; the previous server released the player normally. */
    STORED,
    /**
     * The row of the last save, but the previous server never released the player (it crashed or timed out). Changes
     * made there after its last autosave are lost.
     */
    TAKEN_OVER
}
