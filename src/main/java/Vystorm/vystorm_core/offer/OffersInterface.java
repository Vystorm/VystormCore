package Vystorm.vystorm_core.offer;

import Vystorm.vystorm_core.offer.internal.OfferRegistry;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Offers manager, reached through {@code api.offers()}: plugins offer what they can do under a {@link Contract} and
 * other plugins look it up, without either side depending on the other.
 *
 * <pre>{@code
 * // Provider (e.g. Vystorm Estates): who belongs to a plot
 * api.offers().offer(this, RegionMembers.CONTRACT, new PlotMembers(store));
 *
 * // Consumer (e.g. Vystorm Locks): asks every provider, gets false when none is installed
 * api.offers().uses(this, RegionMembers.CONTRACT, "Plot members open locked containers", () -> config.regionMembers());
 * boolean trusted = RegionMembers.trusts(api.offers().all(RegionMembers.CONTRACT), lockLocation, lockOwner, opener);
 * }</pre>
 *
 * <p>Rules: many providers per contract, ordered by priority (highest first, then registration order). A provider is
 * left out while its plugin is disabled or its availability check answers false. Every provider is handed out
 * wrapped: an exception in a provider is logged once a minute ({@code ProviderFailures}) and that single call
 * answers like {@link Contract#neutral()}. Core takes all offers and links of a plugin back when it is disabled, and
 * offering the same contract again with a provider of the same class (a reload) replaces the old offer. Consumers
 * should look providers up when they need them instead of keeping them, so load order and reloads do not matter.
 *
 * <p>Thread-safe registry; what a provider itself may be called from is part of each contract's Javadoc.
 * Capability {@code CoreApi.Capability.OFFERS}.
 *
 * @since 0.88.2
 */
public interface OffersInterface {
    /** Core's registry. */
    OffersInterface DEFAULT = new OffersInterface() {};

    /** Offers {@code provider} with priority 0, always available. */
    default <T> OfferHandle offer(Plugin owner, Contract<T> contract, T provider) {
        return offer(owner, contract, provider, 0, null);
    }

    /**
     * Offers {@code provider} under {@code contract}.
     *
     * @param priority higher answers first ({@link #first})
     * @param available asked at every lookup; {@code null} = always available (also while it throws: then unavailable)
     */
    default <T> OfferHandle offer(Plugin owner, Contract<T> contract, T provider, int priority, BooleanSupplier available) {
        return OfferRegistry.shared().offer(owner, contract, provider, priority, available);
    }

    /** Takes back every offer of {@code owner} under {@code contract}. */
    default void withdraw(Plugin owner, Contract<?> contract) { OfferRegistry.shared().withdraw(owner, contract); }

    /** Every available provider of the contract, highest priority first (wrapped, see the class comment). */
    default <T> List<T> all(Contract<T> contract) { return OfferRegistry.shared().all(contract); }

    /** The available provider with the highest priority. */
    default <T> Optional<T> first(Contract<T> contract) { return OfferRegistry.shared().first(contract); }

    /** {@link #first} or else the contract's neutral answer: never null. */
    default <T> T any(Contract<T> contract) { return first(contract).orElse(contract.neutral()); }

    /** Whether at least one provider is available. */
    default boolean has(Contract<?> contract) { return OfferRegistry.shared().has(contract); }

    /** Every registered offer (also unavailable ones), for admin views. */
    default List<OfferInfo> offers() { return OfferRegistry.shared().offers(); }

    /**
     * Declares that {@code consumer} uses {@code contract} for a combination with another plugin, so
     * {@code /vadmin links} can show it. Declaring the same contract again replaces the description and switch.
     *
     * @param description one short sentence for server owners, e.g. "Plot members open locked containers"
     * @param switchedOn the consumer's config switch for this combination ({@code null} = always on)
     */
    default void uses(Plugin consumer, Contract<?> contract, String description, BooleanSupplier switchedOn) {
        OfferRegistry.shared().uses(consumer, contract, description, switchedOn);
    }

    /** Every declared combination with its current providers. */
    default List<LinkInfo> links() { return OfferRegistry.shared().links(); }

    /** Takes back every offer and link of {@code owner} (Core does this when a plugin is disabled). */
    default void release(Plugin owner) { OfferRegistry.shared().release(owner); }

    /**
     * Fires a {@link GatherEvent} for blocks a plugin gathered for a player WITHOUT a countable
     * {@code BlockBreakEvent} (timber, one-click harvest); see {@link GatherProbe} for made-up break events. Server
     * thread; does nothing without blocks or for a {@code null} or offline player.
     *
     * @param source the plugin that gathered
     * @param blocks positions of the blocks that are really gone (or reset)
     * @return the fired event, or {@code null} when nothing was fired
     */
    default GatherEvent gathered(Plugin source, Player player, GatherEvent.Kind kind, Material material, List<Location> blocks) {
        return OfferRegistry.shared().gathered(source, player, kind, material, 0, blocks);
    }

    /** Like {@link #gathered(Plugin, Player, GatherEvent.Kind, Material, List)} for work without whole blocks, e.g. picked fruit. */
    default GatherEvent gathered(Plugin source, Player player, GatherEvent.Kind kind, Material material, int amount) {
        return OfferRegistry.shared().gathered(source, player, kind, material, amount, List.of());
    }
}
