package Vystorm.vystorm_core.region;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AreaFlagsTest {
    final UUID worldId = UUID.randomUUID();
    final World world = mock(World.class);
    final RegionService regions = RegionService.get();
    final List<String> logged = new ArrayList<>();
    final List<String> told = new ArrayList<>();
    final AreaFlagRegistry flags = new AreaFlagRegistry(regions, (m, e) -> logged.add(m), (p, f) -> told.add(f.key()));
    final Plugin rails = plugin("VystormRails"), protect = plugin("VystormProtect"), city = plugin("City");

    { when(world.getUID()).thenReturn(worldId); }

    static Plugin plugin(String name) { Plugin p = mock(Plugin.class); when(p.getName()).thenReturn(name); return p; }
    Location at(int x, int z) { return new Location(world, x, 64, z); }
    Region box(String kind, String id, int priority, Map<String, Boolean> set) {
        return new Region(kind, id, "", priority, new RegionShape.Box(worldId, 0, 0, 0, 15, 100, 15), Set.of(), Map.of(), set);
    }

    @AfterEach void reset() { regions.clear(); }

    @Test void keysListsAndReplacement() {
        AreaFlag boost = flags.register(rails, "boost-rails", AreaFlag.Kind.WORLD, "Boost rails", null);
        flags.register(protect, "x", AreaFlag.Kind.PLAYER, null, null);
        AreaFlag stop = flags.register(rails, "station-stop", AreaFlag.Kind.PLAYER, "Stops", "d");
        assertEquals("vystormrails.boost-rails", boost.key());
        assertEquals(List.of("vystormprotect.x", "vystormrails.boost-rails", "vystormrails.station-stop"), flags.all().stream().map(AreaFlag::key).toList());
        assertEquals(List.of(boost, stop), flags.of("vystormrails"));
        assertEquals("x", flags.get("vystormprotect.x").orElseThrow().label(), "a missing label is the id");
        long revision = flags.revision();
        AreaFlag again = flags.register(rails, "boost-rails", AreaFlag.Kind.WORLD, "Boost", null);
        assertEquals(List.of(again, stop), flags.of("VystormRails"), "same id replaces in place");
        assertTrue(flags.revision() > revision);
        assertThrows(IllegalArgumentException.class, () -> flags.register(rails, "Boost Rails", AreaFlag.Kind.WORLD, null, null));
        flags.unregisterOwner(rails);
        assertEquals(List.of("vystormprotect.x"), flags.all().stream().map(AreaFlag::key).toList());
        assertTrue(flags.get("vystormrails.boost-rails").isEmpty());
    }

    @Test void allowedWithoutAnythingAndByRegionFlag() {
        AreaFlag boost = flags.register(rails, "boost-rails", AreaFlag.Kind.WORLD, null, null);
        assertTrue(boost.allowed(at(5, 5)));
        assertTrue(boost.allowed((Location) null));
        regions.register(city, box("city", "c", 10, Map.of("vystormrails.boost-rails", false)));
        assertFalse(boost.allowed(at(5, 5)));
        assertTrue(boost.allowed(at(40, 5)), "outside the region");
        regions.register(city, box("arena", "a", 50, Map.of("vystormrails.boost-rails", true)));
        assertTrue(boost.allowed(at(5, 5)), "the region with the higher priority decides");
    }

    @Test void resolverAnswersForItsOwnRegionsAndDenyWins() throws Exception {
        AreaFlag stop = flags.register(rails, "station-stop", AreaFlag.Kind.PLAYER, null, null);
        AreaFlag boost = flags.register(rails, "boost-rails", AreaFlag.Kind.WORLD, null, null);
        Player member = mock(Player.class), stranger = mock(Player.class);
        // the protection plugin publishes "deny for everyone" and lets its member through
        regions.register(protect, box("safe", "p", 10, Map.of(stop.key(), false, boost.key(), false)));
        assertFalse(stop.allowed(member, at(5, 5)), "without a resolver the published flag counts");
        List<Player> asked = new ArrayList<>();
        AutoCloseable handle = flags.resolver(protect, (flag, player, at) -> {
            asked.add(player);
            if (at.getBlockX() > 15) return null;
            return flag == stop ? player == member : Boolean.FALSE;
        });
        assertTrue(stop.allowed(member, at(5, 5)), "the resolver answers, its region's flag is skipped");
        assertFalse(stop.allowed(stranger, at(5, 5)));
        assertFalse(stop.allowed(at(5, 5)), "an ask about everyone");
        assertTrue(stop.allowed(stranger, at(40, 5)), "no opinion and no region: allowed");
        asked.clear();
        assertFalse(boost.allowed(member, at(5, 5)));
        assertNull(asked.getFirst(), "a WORLD flag never hands the player on");
        // another plugin's region still counts when the resolver has no opinion, and a second resolver's deny wins
        regions.register(city, new Region("city", "far", "", 5, new RegionShape.Box(worldId, 32, 0, 0, 47, 100, 15), Set.of(), Map.of(), Map.of(stop.key(), false)));
        assertFalse(stop.allowed(member, at(40, 5)));
        AutoCloseable second = flags.resolver(city, (flag, player, at) -> at.getBlockX() <= 15 ? Boolean.FALSE : null);
        assertFalse(stop.allowed(member, at(5, 5)), "any deny wins over an allow");
        second.close();
        assertTrue(stop.allowed(member, at(5, 5)));
        handle.close();
        assertFalse(stop.allowed(member, at(5, 5)), "the published flag counts again");
    }

    @Test void failingResolverHasNoSayAndIsLoggedOnce() {
        AreaFlag stop = flags.register(rails, "station-stop", AreaFlag.Kind.PLAYER, null, null);
        flags.resolver(protect, (flag, player, at) -> { throw new IllegalStateException("boom"); });
        assertTrue(stop.allowed(at(5, 5)));
        assertTrue(stop.allowed(at(5, 5)));
        assertEquals(1, logged.size());
        flags.unregisterOwner(protect);
        regions.register(protect, box("safe", "p", 10, Map.of(stop.key(), false)));
        assertFalse(stop.allowed(at(5, 5)), "after the owner is gone its resolver is too");
    }

    @Test void tellsOnDenyAtMostOncePerGap() {
        AreaFlag stop = flags.register(rails, "station-stop", AreaFlag.Kind.PLAYER, null, null);
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        assertTrue(stop.allowedOrTell(p, at(5, 5)));
        assertTrue(told.isEmpty());
        regions.register(city, box("city", "c", 10, Map.of(stop.key(), false)));
        assertFalse(stop.allowedOrTell(p, at(5, 5)));
        assertFalse(stop.allowedOrTell(p, at(5, 5)));
        assertEquals(List.of(stop.key()), told);
    }
}
