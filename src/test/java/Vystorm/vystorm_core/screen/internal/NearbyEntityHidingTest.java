package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class NearbyEntityHidingTest {
    private final Plugin core = mock(Plugin.class);
    private final World world = mock(World.class);
    private final NamespacedKey tag = new NamespacedKey("vystorm_core", "screen");
    private final Location eye = new Location(world, 0.5, 65.6, 0.5);

    private <T extends Entity> T entity(Class<T> type, double z, String name, boolean screen) {
        T e = mock(type);
        when(e.getUniqueId()).thenReturn(UUID.randomUUID());
        when(e.getLocation()).thenReturn(new Location(world, 0.5, 65.6, 0.5 + z));
        when(e.getCustomName()).thenReturn(name);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(pdc.has(any(NamespacedKey.class), any())).thenReturn(screen);
        when(e.getPersistentDataContainer()).thenReturn(pdc);
        return e;
    }

    @Test void givenDistancesAndLabels_whenAsked_thenNearIsAlwaysHiddenAndFarOnlyWithALabel() {
        assertTrue(NearbyEntityHiding.hides(2, false));
        assertTrue(NearbyEntityHiding.hides(NearbyEntityHiding.NEAR, false));
        assertFalse(NearbyEntityHiding.hides(10, false));
        assertTrue(NearbyEntityHiding.hides(10, true));
        assertTrue(NearbyEntityHiding.hides(64, true));
        assertFalse(NearbyEntityHiding.hides(70, true));
        assertFalse(NearbyEntityHiding.hides(Double.NaN, true));
    }

    @Test void givenEntitiesAroundAScreen_whenSwept_thenLabelledAndNearOnesAreHiddenAndShownAgainOnClose() {
        Player viewer = mock(Player.class);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getWorld()).thenReturn(world);
        Entity named = entity(Entity.class, 10, "Villager Tag", false);
        TextDisplay hologram = entity(TextDisplay.class, 30, null, false);
        Player other = entity(Player.class, 20, null, false);
        Entity cowNear = entity(Entity.class, 2, null, false);
        Entity cowFar = entity(Entity.class, 10, null, false);
        TextDisplay ownPanel = entity(TextDisplay.class, 1, null, true);
        Entity seat = entity(Entity.class, 0, null, true);
        Entity vanished = entity(Entity.class, 3, "Vanished", false);
        when(viewer.getVehicle()).thenReturn(seat);
        when(viewer.getNearbyEntities(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(List.of(named, hologram, other, cowNear, cowFar, ownPanel, seat, vanished));
        when(viewer.canSee(any(Entity.class))).thenAnswer(i -> i.getArgument(0) != vanished);

        var hiding = new NearbyEntityHiding(core, tag);
        hiding.sweep(viewer, eye);
        for (Entity e : List.of(named, hologram, other, cowNear)) verify(viewer).hideEntity(core, e);
        for (Entity e : List.of(cowFar, ownPanel, seat, vanished)) verify(viewer, never()).hideEntity(core, e);
        assertEquals(4, hiding.count());

        hiding.sweep(viewer, eye);   // a second sweep hides nothing twice
        verify(viewer, times(1)).hideEntity(core, named);

        hiding.showAll(viewer);
        for (Entity e : List.of(named, hologram, other, cowNear)) verify(viewer).showEntity(core, e);
        verify(viewer, never()).showEntity(core, vanished);
        assertEquals(0, hiding.count());
    }

    @Test void givenAReplacedScreen_whenTheNextAdopts_thenItShowsTheEntitiesOnItsClose() {
        Player viewer = mock(Player.class);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getWorld()).thenReturn(world);
        Entity named = entity(Entity.class, 10, "Tag", false);
        when(viewer.getNearbyEntities(anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of(named));
        when(viewer.canSee(any(Entity.class))).thenReturn(true);
        var before = new NearbyEntityHiding(core, tag);
        before.sweep(viewer, eye);
        var next = new NearbyEntityHiding(core, tag);
        next.adopt(before);
        before.showAll(viewer);
        verify(viewer, never()).showEntity(core, named);
        next.showAll(viewer);
        verify(viewer).showEntity(core, named);
    }

    @Test void givenSweepTimer_whenCounted_thenDueEveryTenTicks() {
        var hiding = new NearbyEntityHiding(core, tag);
        int due = 0;
        for (int i = 0; i < 30; i++) if (hiding.due()) due++;
        assertEquals(3, due);
    }
}
