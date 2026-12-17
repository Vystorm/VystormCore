package Vystorm.vystorm_core.offer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;

/**
 * Contract {@code vystorm:work-places}: places where players and NPCs can work, e.g. the mill, bakery or mine of a
 * WorldForge snap town. Quests use them as targets ("deliver wheat to the mill", "help at the smithy"), NPC plugins
 * as jobs.
 *
 * <p>Server thread. {@link WorkPlace#target()} is unique across providers (it starts with the provider's prefix,
 * e.g. {@code snap:}).
 *
 * @since 0.88.2
 */
public interface WorkPlaces {
    /** The contract with a neutral answer (no work places). */
    Contract<WorkPlaces> CONTRACT = Contract.of("vystorm:work-places", WorkPlaces.class, new WorkPlaces() {});

    /** Every work place of this provider. */
    default List<WorkPlace> all() { return List.of(); }

    /** One work place by {@link WorkPlace#target()}. */
    default Optional<WorkPlace> find(String target) {
        if (target == null) return Optional.empty();
        for (WorkPlace place : all()) if (place.target().equalsIgnoreCase(target)) return Optional.of(place);
        return Optional.empty();
    }

    /**
     * Puts up to {@code amount} items of {@code item} (namespaced id such as {@code minecraft:wheat}) into the work
     * place's input store.
     *
     * @return how many went in (0 when the place does not take the item or is full)
     */
    default int deliver(String target, String item, int amount) { return 0; }

    /**
     * Counts {@code worker} (player or NPC) as working at the station for {@code seconds}, which speeds production up.
     *
     * @return whether the work place accepted it
     */
    default boolean workAt(String target, UUID worker, int seconds) { return false; }

    /**
     * One work place.
     *
     * @param target unique quest target, e.g. {@code snap:t1/p3}
     * @param group town, village or other group id
     * @param type building type, e.g. {@code mill}, {@code bakery}, {@code mine}
     * @param job job id of the worker there, e.g. {@code miller}
     * @param station where the work happens; {@code standAt} where a worker stands; {@code input}/{@code output} the
     *     stores (each may be null)
     * @param accepts item ids the input store takes; {@code produces} item ids it makes
     * @param quest a default sentence for a quest, e.g. "deliver wheat to the mill"
     * @param status provider status, e.g. {@code WORKING}, {@code NO_WORKER}
     * @param built false while it is still a building site
     */
    record WorkPlace(String target, String group, String type, String job, Location station, Location standAt,
                     Location input, Location output, List<String> accepts, List<String> produces, String quest,
                     String status, boolean built) {
        public WorkPlace {
            Objects.requireNonNull(target, "target");
            group = group == null ? "" : group;
            type = type == null ? "" : type;
            job = job == null ? "" : job;
            accepts = accepts == null ? List.of() : List.copyOf(accepts);
            produces = produces == null ? List.of() : List.copyOf(produces);
            quest = quest == null ? "" : quest;
            status = status == null ? "" : status;
        }

        /** Distance check against {@link #standAt()} (or {@link #station()}), same world only. */
        public boolean near(Location location, double radius) {
            Location point = standAt != null ? standAt : station;
            if (point == null || location == null || point.getWorld() == null || !point.getWorld().equals(location.getWorld())) return false;
            return point.distanceSquared(location) <= radius * radius;
        }
    }

    /** Every work place of all {@code providers}. */
    static List<WorkPlace> allOf(Collection<WorkPlaces> providers) {
        List<WorkPlace> result = new ArrayList<>();
        if (providers != null) for (WorkPlaces provider : providers) {
            List<WorkPlace> places = provider.all();
            if (places != null) for (WorkPlace place : places) if (place != null) result.add(place);
        }
        return result;
    }

    /** The provider that knows {@code target}. */
    static Optional<WorkPlaces> ownerOf(Collection<WorkPlaces> providers, String target) {
        if (providers != null && target != null)
            for (WorkPlaces provider : providers) if (provider.find(target).isPresent()) return Optional.of(provider);
        return Optional.empty();
    }

    /** Work places of all providers whose stand point is within {@code radius} of {@code location}. */
    static List<WorkPlace> near(Collection<WorkPlaces> providers, Location location, double radius) {
        List<WorkPlace> result = new ArrayList<>();
        for (WorkPlace place : allOf(providers)) if (place.near(location, radius)) result.add(place);
        return result;
    }
}
