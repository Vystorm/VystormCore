package Vystorm.vystorm_core.hub.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubItemSuppressionTest {
    final HubItemSuppression registry = HubItemSuppression.get();
    final List<Player> synced = new ArrayList<>();
    final Player player = mock(Player.class);
    final Plugin arena = plugin("Arena");
    final Plugin estates = plugin("Estates");

    HubItemSuppressionTest() {
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        registry.clear();
        registry.syncWith(synced::add);
    }

    @AfterEach void reset() {
        registry.syncWith(null);
        registry.clear();
    }

    static Plugin plugin(String name) {
        Plugin p = mock(Plugin.class);
        when(p.getName()).thenReturn(name);
        return p;
    }

    @Test void suppressRemovesOnceAndReleaseReturnsOnce() {
        registry.suppress(arena, player);
        assertTrue(registry.suppressed(player));
        assertEquals(1, synced.size(), "first suppression syncs so the compass is removed");
        registry.release(arena, player);
        assertFalse(registry.suppressed(player));
        assertEquals(2, synced.size(), "last release syncs so the compass comes back");
    }

    @Test void countedPerOwner() {
        registry.suppress(arena, player);
        registry.suppress(arena, player);
        registry.suppress(estates, player);
        registry.release(arena, player);
        registry.release(estates, player);
        assertTrue(registry.suppressed(player), "one Arena hold is still open");
        registry.release(arena, player);
        assertFalse(registry.suppressed(player));
        assertEquals(2, synced.size());
    }

    @Test void foreignReleaseDoesNothing() {
        registry.suppress(arena, player);
        registry.release(estates, player);
        assertTrue(registry.suppressed(player));
        assertEquals(1, synced.size());
    }

    @Test void quitForgetsEverything() {
        registry.suppress(arena, player);
        registry.forget(player.getUniqueId());
        assertFalse(registry.suppressed(player));
    }

    @Test void releaseOwnerFreesOnlyPlayersWithoutOtherHolds() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        registry.add("Arena", a);
        registry.add("Arena", b);
        registry.add("Estates", b);
        assertEquals(List.of(a), registry.releaseOwner("Arena"));
        assertFalse(registry.suppressed(a));
        assertTrue(registry.suppressed(b));
    }
}
