package Vystorm.vystorm_core.region;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AreaFlagExplicitTest {
    final UUID worldId = UUID.randomUUID();
    final World world = mock(World.class);
    final RegionService regions = RegionService.get();
    final AreaFlagRegistry flags = new AreaFlagRegistry(regions, (m, e) -> {}, (p, f) -> {});
    final Plugin bloodMoon = AreaFlagsTest.plugin("BloodMoon"), protect = AreaFlagsTest.plugin("VystormProtect"), city = AreaFlagsTest.plugin("City");

    { when(world.getUID()).thenReturn(worldId); }

    Location at(int x, int z) { return new Location(world, x, 64, z); }

    Region box(String id, int priority, Map<String, Boolean> set) {
        return new Region("zone", id, "", priority, new RegionShape.Box(worldId, 0, 0, 0, 15, 100, 15), Set.of(), Map.of(), set);
    }

    @AfterEach void reset() { regions.clear(); }

    @Test void givenNothingSet_whenAsked_thenEmptyWhileAllowedIsTrue() {
        AreaFlag boss = flags.register(bloodMoon, "boss-spawn", AreaFlag.Kind.WORLD, null, null);
        assertEquals(Optional.empty(), boss.explicit(at(5, 5)));
        assertTrue(boss.allowed(at(5, 5)));
        assertEquals(Optional.empty(), boss.explicit(null));
        regions.register(city, box("c", 10, Map.of("other.flag", false)));
        assertEquals(Optional.empty(), boss.explicit(at(5, 5)), "a region without this flag has no say");
    }

    @Test void givenRegionAllows_whenAsked_thenExplicitTrue() {
        AreaFlag boss = flags.register(bloodMoon, "boss-spawn", AreaFlag.Kind.WORLD, null, null);
        regions.register(protect, box("arena", 10, Map.of(boss.key(), true)));
        assertEquals(Optional.of(true), boss.explicit(at(5, 5)));
        assertEquals(Optional.empty(), boss.explicit(at(40, 5)), "outside the zone");
    }

    @Test void givenDenyAnywhere_whenAsked_thenDenyWins() throws Exception {
        AreaFlag boss = flags.register(bloodMoon, "boss-spawn", AreaFlag.Kind.WORLD, null, null);
        regions.register(city, box("c", 10, Map.of(boss.key(), false)));
        assertEquals(Optional.of(false), boss.explicit(at(5, 5)));
        regions.clear();
        flags.resolver(protect, (flag, player, where) -> Boolean.TRUE);
        AutoCloseable deny = flags.resolver(city, (flag, player, where) -> Boolean.FALSE);
        assertEquals(Optional.of(false), boss.explicit(at(5, 5)), "a resolver's deny wins over another's allow");
        deny.close();
        assertEquals(Optional.of(true), boss.explicit(at(5, 5)));
    }
}
