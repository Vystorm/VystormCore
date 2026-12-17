package Vystorm.vystorm_core.offer;

import Vystorm.vystorm_core.offer.internal.OfferRegistry;
import Vystorm.vystorm_core.offer.internal.RegistryOffers;
import java.util.function.Consumer;
import org.bukkit.event.Event;

/**
 * Test helper for plugins: an offers manager with its own empty registry, independent of Core's shared one.
 * Gather events go to {@code events} instead of Bukkit; every thread counts as the server thread.
 *
 * <pre>{@code
 * List<Event> fired = new ArrayList<>();
 * OffersInterface offers = OfferTesting.detached(fired::add);
 * offers.offer(plugin, RegionMembers.CONTRACT, location -> List.of(...));
 * }</pre>
 *
 * @since 0.88.2
 */
public final class OfferTesting {
    private OfferTesting() {}

    public static OffersInterface detached(Consumer<Event> events) {
        return new RegistryOffers(OfferRegistry.detached(events == null ? event -> { } : events));
    }

    public static OffersInterface detached() { return detached(null); }
}
