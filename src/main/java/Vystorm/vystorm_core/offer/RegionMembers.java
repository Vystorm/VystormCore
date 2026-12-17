package Vystorm.vystorm_core.offer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;

/**
 * Contract {@code vystorm:region-members}: who owns or belongs to an area at a position. Offered by plugins that
 * manage plots and areas (Vystorm Estates, Vystorm Protect, city plugins); read by plugins that want to trust the
 * members of a place (Vystorm Locks, Vystorm Paddock). The edit protection ({@code area().mayEdit}) answers "may this
 * happen here"; this contract answers "who belongs here".
 *
 * <p>Server thread. Providers answer from memory (no disk, no chunk loads).
 *
 * @since 0.88.2
 */
public interface RegionMembers {
    /** The contract with a neutral answer (no areas anywhere). */
    Contract<RegionMembers> CONTRACT = Contract.of("vystorm:region-members", RegionMembers.class, new RegionMembers() {});

    /** The provider's areas that contain {@code location}; empty when none. */
    default List<MemberArea> at(Location location) { return List.of(); }

    /**
     * One area with its owners and members.
     *
     * @param id stable id inside the provider, e.g. {@code plot:market-3}
     * @param label short name for players, e.g. "Market 3"
     */
    record MemberArea(String id, String label, Set<UUID> owners, Set<UUID> members) {
        public MemberArea {
            Objects.requireNonNull(id, "id");
            label = label == null ? id : label;
            owners = Set.copyOf(owners);
            members = Set.copyOf(members);
        }

        public boolean owns(UUID player) { return player != null && owners.contains(player); }

        /** Owner or member. */
        public boolean includes(UUID player) { return player != null && (owners.contains(player) || members.contains(player)); }
    }

    /** All areas of all {@code providers} at {@code location}. */
    static List<MemberArea> areasAt(Collection<RegionMembers> providers, Location location) {
        List<MemberArea> result = new ArrayList<>();
        if (providers == null || location == null) return result;
        for (RegionMembers provider : providers) {
            List<MemberArea> areas = provider.at(location);
            if (areas != null) for (MemberArea area : areas) if (area != null) result.add(area);
        }
        return result;
    }

    /**
     * Whether something that belongs to {@code holder} and stands at {@code location} is open to {@code visitor}
     * because {@code holder} OWNS an area there and {@code visitor} belongs to the same area. Members do not trust
     * each other: what a plain member keeps in somebody else's area stays private. Asked live, so leaving the area
     * ends the trust at once; nothing is stored. False for the same player, unknown players or no providers.
     */
    static boolean trusts(Collection<RegionMembers> providers, Location location, UUID holder, UUID visitor) {
        if (holder == null || visitor == null || holder.equals(visitor)) return false;
        for (MemberArea area : areasAt(providers, location)) if (area.owns(holder) && area.includes(visitor)) return true;
        return false;
    }
}
