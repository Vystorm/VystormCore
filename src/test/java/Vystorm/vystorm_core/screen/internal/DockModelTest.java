package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.DockSide;
import Vystorm.vystorm_core.screen.DockTile;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

class DockModelTest {
    static final UUID ALEX = UUID.randomUUID(), BOB = UUID.randomUUID();

    /** The player's Core settings: text per player. */
    static final class MapStore implements DockModel.Store {
        final Map<UUID, String> saved = new HashMap<>();
        int writes;
        public String load(UUID player) { return saved.get(player); }
        public void save(UUID player, String text) { saved.put(player, text); writes++; }
    }

    static DockModel<String> model(MapStore store) {
        DockModel<String> model = new DockModel<>(store);
        model.register("VystormQuests", DockTile.of("tracker", Component.text("Quests"), 2).inHubTab("quests"), "q");
        model.register("VystormChat", DockTile.of("hud", Component.text("Chat"), 2).pinned(), "c");
        model.register("VystormSkills", DockTile.of("card", Component.text("Skills"), 1).onSide(DockSide.LEFT), "s");
        return model;
    }

    static List<String> keys(List<DockModel.Tile<String>> tiles) { return tiles.stream().map(DockModel.Tile::key).toList(); }

    @Test
    void givenAPin_whenTheModelIsBuiltAgainFromTheStore_thenThePinIsStillThere() {
        MapStore store = new MapStore();
        DockModel<String> first = model(store);
        first.pin(ALEX, "vystormquests:tracker");
        assertTrue(first.pinned(ALEX, "vystormquests:tracker"));
        assertFalse(first.pinned(BOB, "vystormquests:tracker"), "pins are per player");

        DockModel<String> second = model(store);   // server restart / rejoin
        assertTrue(second.pinned(ALEX, "vystormquests:tracker"));
        assertEquals(List.of("vystormquests:tracker", "vystormchat:hud"), keys(second.order(ALEX).get(DockSide.RIGHT)));
    }

    @Test
    void givenAnUnpin_whenReloaded_thenItStaysRemovedEvenForATilePinnedByDefault() {
        MapStore store = new MapStore();
        DockModel<String> first = model(store);
        assertTrue(first.pinned(ALEX, "vystormchat:hud"), "default pin");
        first.pin(ALEX, "vystormquests:tracker");
        first.unpin(ALEX, "vystormquests:tracker");
        first.unpin(ALEX, "vystormchat:hud");

        DockModel<String> second = model(store);
        assertFalse(second.pinned(ALEX, "vystormquests:tracker"));
        assertFalse(second.pinned(ALEX, "vystormchat:hud"));
        assertTrue(second.order(ALEX).get(DockSide.RIGHT).isEmpty());
        assertTrue(second.pinned(BOB, "vystormchat:hud"), "another player keeps the default");

        second.pin(ALEX, "vystormchat:hud");
        assertTrue(model(store).pinned(ALEX, "vystormchat:hud"), "pinning again clears the removal");
    }

    @Test
    void givenPins_whenOrdered_thenPinOrderFirstThenDefaultsAndEachOnItsSide() {
        DockModel<String> model = model(new MapStore());
        model.pin(ALEX, "vystormskills:card");
        model.pin(ALEX, "vystormquests:tracker");
        var order = model.order(ALEX);
        assertEquals(List.of("vystormquests:tracker", "vystormchat:hud"), keys(order.get(DockSide.RIGHT)));
        assertEquals(List.of("vystormskills:card"), keys(order.get(DockSide.LEFT)));
    }

    @Test
    void givenAFlip_whenReloaded_thenTheTileStaysOnTheOtherSide() {
        MapStore store = new MapStore();
        DockModel<String> model = model(store);
        assertEquals(DockSide.LEFT, model.flip(ALEX, "vystormchat:hud"));
        DockModel<String> again = model(store);
        assertEquals(DockSide.LEFT, again.side(ALEX, "vystormchat:hud"));
        assertEquals(List.of("vystormchat:hud"), keys(again.order(ALEX).get(DockSide.LEFT)));
    }

    @Test
    void givenToggle_whenUsedTwice_thenPinnedThenRemovedAndEveryChangeIsSaved() {
        MapStore store = new MapStore();
        DockModel<String> model = model(store);
        assertTrue(model.toggle(ALEX, "vystormquests:tracker"));
        assertFalse(model.toggle(ALEX, "vystormquests:tracker"));
        assertEquals(2, store.writes);
    }

    @Test
    void givenAHubTab_whenLinked_thenOnlyTilesOfThatPluginTabAnswer() {
        DockModel<String> model = model(new MapStore());
        assertEquals(List.of("vystormquests:tracker"), keys(model.linked("vystormquests:quests")));
        assertTrue(model.linked("vystormchat:quests").isEmpty());
        assertTrue(model.linked(null).isEmpty());
    }

    @Test
    void givenAPinOfAnUnregisteredTile_whenOrdered_thenItIsSkippedButKept() {
        MapStore store = new MapStore();
        DockModel<String> model = model(store);
        model.pin(ALEX, "vystormquests:tracker");
        model.removeAll("VystormQuests");
        assertTrue(model.order(ALEX).get(DockSide.RIGHT).stream().noneMatch(t -> t.key().equals("vystormquests:tracker")));
        DockModel<String> back = model(store);
        assertTrue(back.pinned(ALEX, "vystormquests:tracker"), "the pin comes back with the plugin");
    }

    @Test
    void givenAnotherPluginsTile_whenUnregisteredByThatOtherPlugin_thenRefused() {
        DockModel<String> model = model(new MapStore());
        assertEquals("other:hud", model.register("Other", DockTile.of("hud", Component.text("x"), 1), "o"), "same local id, own key");
        assertFalse(model.unregister("Other", "vystormchat:hud"));
        assertNotNull(model.tile("vystormchat:hud"));
        assertTrue(model.unregister("VystormChat", "hud"));
    }

    @Test
    void givenBrokenOrForeignText_whenParsed_thenOnlyValidEntriesSurviveAndEncodeRoundTrips() {
        DockPins pins = DockPins.parse("R|a:b,X|c:d,L|Bad Key,L|e:f,,-|g:h,R|a:b,R|nocolon");
        assertEquals(List.of(new DockPins.Pin("a:b", DockSide.RIGHT), new DockPins.Pin("e:f", DockSide.LEFT)), pins.pins());
        assertTrue(pins.removed("g:h"));
        assertEquals("R|a:b,L|e:f,-|g:h", pins.encode());
        assertEquals(pins.encode(), DockPins.parse(pins.encode()).encode());
        assertTrue(DockPins.parse(null).pins().isEmpty());
    }
}
