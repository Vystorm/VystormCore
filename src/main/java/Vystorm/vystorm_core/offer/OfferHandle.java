package Vystorm.vystorm_core.offer;

/**
 * One offer of a plugin, returned by {@code api.offers().offer(..)}. {@link #withdraw()} takes it back (idempotent);
 * Core also takes it back when the owner plugin is disabled.
 *
 * @since 0.88.2
 */
public interface OfferHandle {
    /** Takes the offer back. Calling it again does nothing. */
    void withdraw();

    /** Whether the offer is still registered (not withdrawn, owner not disabled). */
    boolean active();
}
