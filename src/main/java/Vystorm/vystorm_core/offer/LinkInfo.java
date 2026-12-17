package Vystorm.vystorm_core.offer;

import java.util.List;

/**
 * One combination a plugin declared with {@code api.offers().uses(..)}: the consumer, the contract it reads, a short
 * description, whether its switch is on, and the plugins that offer the contract right now (empty: the partner is
 * missing, so the combination does nothing).
 *
 * @since 0.88.2
 */
public record LinkInfo(String consumer, String contract, String description, boolean switchedOn, List<String> providers) {
    public LinkInfo { providers = List.copyOf(providers); }

    /** Switched on and at least one provider is there. */
    public boolean active() { return switchedOn && !providers.isEmpty(); }
}
