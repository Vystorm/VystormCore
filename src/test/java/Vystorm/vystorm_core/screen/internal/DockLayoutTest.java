package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class DockLayoutTest {
    @Test
    void givenTilesOfOneSlot_whenPlaced_thenTheyStackFromTheTopInOrder() {
        var result = DockLayout.place(List.of(new DockLayout.Item("a:x", 1), new DockLayout.Item("b:y", 1), new DockLayout.Item("c:z", 1)), 8);
        assertEquals(List.of(new DockLayout.Placement("a:x", 0, 1), new DockLayout.Placement("b:y", 1, 1), new DockLayout.Placement("c:z", 2, 1)), result.placed());
        assertTrue(result.overflow().isEmpty());
    }

    @Test
    void givenATileSpanningSlots_whenPlaced_thenItTakesConsecutiveSlotsAndTheNextStartsBelow() {
        var result = DockLayout.place(List.of(new DockLayout.Item("quests:tracker", 3), new DockLayout.Item("chat:hud", 2)), 8);
        assertEquals(new DockLayout.Placement("quests:tracker", 0, 3), result.placed().get(0));
        assertEquals(new DockLayout.Placement("chat:hud", 3, 2), result.placed().get(1));
    }

    @Test
    void givenMoreThanFits_whenPlaced_thenTheRestOverflowsAndASmallerLaterTileStillFits() {
        var result = DockLayout.place(List.of(new DockLayout.Item("a:big", 5), new DockLayout.Item("b:big", 4),
                new DockLayout.Item("c:small", 2), new DockLayout.Item("d:one", 1)), 8);
        assertEquals(List.of("a:big", "c:small", "d:one"), result.placed().stream().map(DockLayout.Placement::key).toList());
        assertEquals(List.of("b:big"), result.overflow());
        assertEquals(7, result.placed().get(2).slot());
    }

    @Test
    void givenATileTallerThanTheDock_whenPlaced_thenItOverflowsAndNothingElseMoves() {
        var result = DockLayout.place(List.of(new DockLayout.Item("a:huge", 9), new DockLayout.Item("b:one", 1)), 8);
        assertEquals(List.of(new DockLayout.Placement("b:one", 0, 1)), result.placed());
        assertEquals(List.of("a:huge"), result.overflow());
    }

    @Test
    void givenNoRoom_whenPlaced_thenEverythingOverflows() {
        var result = DockLayout.place(List.of(new DockLayout.Item("a:x", 1)), 0);
        assertTrue(result.placed().isEmpty());
        assertEquals(List.of("a:x"), result.overflow());
    }
}
