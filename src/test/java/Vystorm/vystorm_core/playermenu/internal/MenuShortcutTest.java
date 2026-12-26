package Vystorm.vystorm_core.playermenu.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MenuShortcutTest {
    private long now = 10_000;
    private final MenuShortcut shortcut = new MenuShortcut(() -> now, () -> true, p -> false);
    private final UUID player = UUID.randomUUID();

    @Test void givenTwoFastLeftClicks_thenOpens() {
        assertFalse(shortcut.leftClick(player));
        now += 200;
        assertTrue(shortcut.leftClick(player));
    }

    @Test void givenTwoSlowLeftClicks_thenNothing() {
        shortcut.leftClick(player);
        now += 300;
        assertFalse(shortcut.leftClick(player));
    }

    @Test void givenSlowThenFast_thenSecondPairOpens() {
        shortcut.leftClick(player);
        now += 300;
        assertFalse(shortcut.leftClick(player));
        now += 100;
        assertTrue(shortcut.leftClick(player), "the slow click starts the next pair");
    }

    @Test void givenOpened_thenThirdClickStartsFresh() {
        shortcut.leftClick(player);
        now += 100;
        assertTrue(shortcut.leftClick(player));
        now += 100;
        assertFalse(shortcut.leftClick(player));
    }

    @Test void givenOneClickArrivingTwice_thenNothing() {
        assertFalse(shortcut.leftClick(player));
        now += 30;
        assertFalse(shortcut.leftClick(player), "two signals of one click are one click");
        now += 150;
        assertTrue(shortcut.leftClick(player), "a real second click still opens");
    }

    @Test void givenBlockClicks_thenTheyNeverCount() {
        assertTrue(MenuShortcut.counts(org.bukkit.event.block.Action.LEFT_CLICK_AIR));
        assertFalse(MenuShortcut.counts(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK), "mining or breaking while sneaking");
        assertFalse(MenuShortcut.counts(org.bukkit.event.block.Action.RIGHT_CLICK_AIR));
        assertFalse(MenuShortcut.counts(org.bukkit.event.block.Action.PHYSICAL));
    }

    @Test void givenStages_whenSneakDoubleClickIntoAir_thenMenuOpensThroughCoreWithoutACommand() {
        var bus = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.detached();
        var core = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.plugin("vystorm_core");
        java.util.List<org.bukkit.entity.Player> opened = new java.util.ArrayList<>();
        new MenuShortcut(() -> now, () -> true, p -> false, opened::add).registerStages(core, bus.stages());
        var handlers = bus.handlers(org.bukkit.event.player.PlayerInteractEvent.class);
        assertEquals(1, handlers.size());
        assertEquals(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ACT, handlers.getFirst().stage());
        assertTrue(handlers.getFirst().receivesCancelled(), "clicks into the air arrive cancelled");
        var p = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(p.getUniqueId()).thenReturn(player);
        org.mockito.Mockito.when(p.isSneaking()).thenReturn(true);
        org.mockito.Mockito.when(p.hasPermission("vystorm_core.menu")).thenReturn(true);
        bus.fire(new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.LEFT_CLICK_AIR, null, null, org.bukkit.block.BlockFace.SELF));
        now += 200;
        var second = bus.fire(new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.LEFT_CLICK_AIR, null, null, org.bukkit.block.BlockFace.SELF));
        assertEquals(java.util.List.of(p), opened);
        assertTrue(second.isCancelled());
        org.mockito.Mockito.verify(p, org.mockito.Mockito.never()).performCommand(org.mockito.ArgumentMatchers.anyString());
    }
}
