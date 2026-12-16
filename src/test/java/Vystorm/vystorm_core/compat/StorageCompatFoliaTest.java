package Vystorm.vystorm_core.compat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.schedule.internal.Dispatch;
import Vystorm.vystorm_core.schedule.internal.Dispatchers;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Horse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 0.88.1: spawnAt of a detached entity on Folia (Paddock summon). The deserialized animal keeps its stored position in
 * another region; Bukkit's isInWorld() there throws "Accessing entity state off owning region's thread". Core now reads
 * the server's flag without that check and lets the server's own spawnAt add it where it lands.
 */
class StorageCompatFoliaTest {
    final Dispatch dispatch = mock(Dispatch.class);
    final World world = mock(World.class);
    final Location landing = new Location(world, 10.5, 64, 10.5);
    final Horse stored = mock(Horse.class);
    final java.util.function.Predicate<org.bukkit.entity.Entity> raw = StorageCompat.rawInWorld;

    @AfterEach
    void restore() { Dispatchers.useForTests(null, null); StorageCompat.rawInWorld = raw; }

    void folia(boolean ownsEntity, boolean ownsLanding) {
        Dispatchers.useForTests(p -> dispatch, true);
        when(dispatch.owns(stored)).thenReturn(ownsEntity);
        when(dispatch.owns(landing)).thenReturn(ownsLanding);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(stored.isInWorld()).thenThrow(new IllegalStateException("Accessing entity state off owning region's thread"));
        when(stored.spawnAt(landing)).thenReturn(true);
    }

    @Test
    void givenFoliaAndADetachedEntityFromAnotherRegion_whenSpawnedHere_thenNoCheckedReadAndTheServerAddsIt() {
        folia(false, true);
        StorageCompat.rawInWorld = e -> false;
        assertTrue(StorageCompat.spawnAt(stored, landing));
        verify(stored, never()).isInWorld();
        verify(stored).spawnAt(landing);
    }

    @Test
    void givenFoliaAndAnEntityThatIsInAWorldElsewhere_whenSpawned_thenRefusedWithoutTouchingIt() {
        folia(false, true);
        StorageCompat.rawInWorld = e -> true;
        assertThrows(IllegalArgumentException.class, () -> StorageCompat.spawnAt(stored, landing));
        verify(stored, never()).spawnAt(any(Location.class));
    }

    @Test
    void givenFolia_whenTheLandingIsInAnotherRegion_thenAClearErrorInsteadOfAnOffThreadAdd() {
        folia(false, false);
        StorageCompat.rawInWorld = e -> false;
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> StorageCompat.spawnAt(stored, landing));
        assertTrue(e.getMessage().contains("target location"));
        verify(stored, never()).spawnAt(any(Location.class));
    }

    @Test
    void givenPaper_whenSpawned_thenBukkitsOwnCheckAsBefore() {
        Dispatchers.useForTests(null, false);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(stored.isInWorld()).thenReturn(false);
        when(stored.spawnAt(landing)).thenReturn(true);
        StorageCompat.rawInWorld = e -> { throw new AssertionError("not on Paper"); };
        assertTrue(StorageCompat.spawnAt(stored, landing));
        verify(stored).isInWorld();
    }
}
