package Vystorm.vystorm_core.offer.internal;

import Vystorm.vystorm_core.offer.Contract;
import Vystorm.vystorm_core.offer.GatherEvent;
import Vystorm.vystorm_core.offer.LinkInfo;
import Vystorm.vystorm_core.offer.OfferHandle;
import Vystorm.vystorm_core.offer.OfferInfo;
import Vystorm.vystorm_core.offer.OffersInterface;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * {@link OffersInterface} over one given registry (tests).
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class RegistryOffers implements OffersInterface {
    private final OfferRegistry registry;

    public RegistryOffers(OfferRegistry registry) { this.registry = registry; }

    public OfferRegistry registry() { return registry; }

    @Override public <T> OfferHandle offer(Plugin owner, Contract<T> contract, T provider, int priority, BooleanSupplier available) { return registry.offer(owner, contract, provider, priority, available); }
    @Override public void withdraw(Plugin owner, Contract<?> contract) { registry.withdraw(owner, contract); }
    @Override public <T> List<T> all(Contract<T> contract) { return registry.all(contract); }
    @Override public <T> Optional<T> first(Contract<T> contract) { return registry.first(contract); }
    @Override public boolean has(Contract<?> contract) { return registry.has(contract); }
    @Override public List<OfferInfo> offers() { return registry.offers(); }
    @Override public void uses(Plugin consumer, Contract<?> contract, String description, BooleanSupplier switchedOn) { registry.uses(consumer, contract, description, switchedOn); }
    @Override public List<LinkInfo> links() { return registry.links(); }
    @Override public void release(Plugin owner) { registry.release(owner); }
    @Override public GatherEvent gathered(Plugin source, Player player, GatherEvent.Kind kind, Material material, List<Location> blocks) { return registry.gathered(source, player, kind, material, 0, blocks); }
    @Override public GatherEvent gathered(Plugin source, Player player, GatherEvent.Kind kind, Material material, int amount) { return registry.gathered(source, player, kind, material, amount, List.of()); }
}
