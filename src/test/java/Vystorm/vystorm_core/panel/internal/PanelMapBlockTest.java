package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.panel.MapView;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelNode;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Situation map block (capability {@code panel-map}): written document, shared schema, fallbacks and screen layout. */
class PanelMapBlockTest {
    static MapView view() {
        return MapView.around("world", 100, 200).scale(2).facing(180f)
                .marker(MapMarker.of(200, 100, MapMarker.Shape.DOT, MapMarker.RED, "Boss far"))   // dx 100, dz -100: NE, 141
                .marker(MapMarker.of(100, 230, MapMarker.Shape.DIAMOND, MapMarker.GOLD, "Boss near"))   // S, 30
                .marker(MapMarker.of(101, 200, MapMarker.Shape.SQUARE, MapMarker.BLUE, "Beacon"))   // here
                .build();
    }

    static Panel page(MapView view) {
        return Panel.page("Overview").size(Panel.Size.LARGE).children(Ui.heading("Situation"), Ui.map("lage", view).tiles(2, 2));
    }

    static JsonObject mapElement(JsonObject raw) {
        return raw.getAsJsonObject("root").getAsJsonArray("children").get(1).getAsJsonObject();
    }

    @Test
    void givenMapElement_whenWritten_thenTheSharedSchemaSeesATextWithOneLinePerMarkerNearestFirst() {
        JsonObject raw = PanelTesting.render("t:p", page(view()), null);
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        PanelNode node = d.byId().get("lage");
        PanelNode.Text text = assertInstanceOf(PanelNode.Text.class, node, "every route reads a plain text block");
        List<String> lines = text.lines().stream().map(l -> l.plainText()).toList();
        assertEquals(3, lines.size(), lines.toString());
        assertTrue(lines.get(0).startsWith("Beacon") && lines.get(0).contains("here"), lines.get(0));
        assertTrue(lines.get(1).startsWith("Boss near") && lines.get(1).contains("30 m") && lines.get(1).contains("south"), lines.get(1));
        assertTrue(lines.get(2).startsWith("Boss far") && lines.get(2).contains("141 m") && lines.get(2).contains("north-east"), lines.get(2));
        assertTrue(d.problems().isEmpty(), "no unsupported element for the client mod: " + d.problems());
    }

    @Test
    void givenMapElement_whenWritten_thenTheScreenOnlyMapFieldCarriesCentreScaleTilesAndMarkers() {
        JsonObject el = mapElement(PanelTesting.render("t:p", page(view()), null));
        assertEquals("map", el.get("look").getAsString());
        PanelMapSpec spec = PanelMapSpec.fromJson(el.get("map"));
        assertNotNull(spec);
        assertEquals("world", spec.world());
        assertEquals(100, spec.x());
        assertEquals(200, spec.z());
        assertEquals(2, spec.scale());
        assertEquals(180f, spec.facing());
        assertEquals(new ScreenWidget.MapGrid(2, 2), spec.grid());
        assertEquals(3, spec.markers().size());
        assertEquals(new PanelMapSpec.Marker(200, 100, MapMarker.Shape.DOT, MapMarker.RED), spec.markers().getFirst());
    }

    @Test
    void givenSpec_whenItRoundTripsThroughJson_thenNothingIsLostAndBrokenJsonGivesNull() {
        PanelMapSpec spec = PanelMapSpec.of(view(), 3, 1);
        assertEquals(spec, PanelMapSpec.fromJson(spec.toJson()));
        JsonObject broken = spec.toJson();
        broken.addProperty("cols", 9);
        assertNull(PanelMapSpec.fromJson(broken), "tiles outside 1..3 are refused");
        assertNull(PanelMapSpec.fromJson(null));
    }

    @Test
    void givenNoMarkers_whenWritten_thenOneEmptyLineKeepsTheTextValid() {
        JsonObject raw = PanelTesting.render("t:p", page(MapView.around("world", 0, 0).build()), null);
        PanelNode.Text text = (PanelNode.Text) PanelSchema.document(raw, Deadline.NONE).byId().get("lage");
        assertEquals(1, text.lines().size());
        assertFalse(text.lines().getFirst().plainText().isBlank());
    }

    @Test
    void givenManyMarkers_whenWritten_thenSixteenLinesAndAMoreLine() {
        MapView.Builder b = MapView.around("world", 0, 0);
        for (int i = 0; i < 20; i++) b.marker(MapMarker.of(i * 10 + 10, 0, MapMarker.Shape.DOT, MapMarker.RED, "M" + i));
        JsonObject raw = PanelTesting.render("t:p", page(b.build()), null);
        PanelNode.Text text = (PanelNode.Text) PanelSchema.document(raw, Deadline.NONE).byId().get("lage");
        assertEquals(PanelMapLines.MAX_LINES + 1, text.lines().size());
        assertTrue(text.lines().getLast().plainText().contains("4"), text.lines().getLast().plainText());
    }

    @Test
    void givenMapPage_whenDowngradedToADialog_thenTheMapIsItsTextAndThePageStaysCapable() {
        JsonObject raw = PanelTesting.render("t:p", page(view()), null);
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        DialogDowngrade.Plan plan = DialogDowngrade.plan(d, Map.of(), 0, false);
        assertTrue(plan.capable(), plan.reason());
    }

    @Test
    void givenMapPage_whenLaidOutAsAScreen_thenOneMapWidgetWithTheGridSquarePixelsAndTheLinesAsHint() {
        PanelScreenLayout.Result r = PanelBlocksTest.layout(page(view()));
        List<ScreenWidget> maps = r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.MAP).toList();
        assertEquals(1, maps.size());
        ScreenWidget map = maps.getFirst();
        assertEquals("map:lage@2x2", map.id());
        assertEquals(new ScreenWidget.MapGrid(2, 2), map.mapGrid());
        assertEquals(map.width() * 254 / 256, map.height(), 1e-9, "square pixels");
        assertTrue(ScreenLayoutTesting.text(map).contains("Boss far"), "placeholder text = the fallback lines");
        assertTrue(r.hints().get(map.id()) != null, "hover shows the lines");
        assertEquals(PanelMapSpec.of(view(), 2, 2), r.maps().get(map.id()), "the runtime learns what to draw");
    }

    @Test
    void givenNarrowSmallPage_whenLaidOut_thenTheMapShrinksToTheColumn() {
        Panel small = Panel.page("Small").size(Panel.Size.SMALL).children(Ui.map("lage", view()).tiles(3, 3));
        PanelScreenLayout.Result r = PanelBlocksTest.layout(small);
        ScreenWidget map = r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.MAP).findFirst().orElseThrow();
        assertTrue(map.u() + map.width() <= r.layout().width() + 1e-9, "inside the panel");
    }

    @Test
    void givenTiles_whenOutOfRange_thenRefused() {
        assertThrows(IllegalArgumentException.class, () -> Ui.map("x", view()).tiles(0, 1));
        assertThrows(IllegalArgumentException.class, () -> Ui.map("x", view()).tiles(4, 1));
        assertThrows(IllegalArgumentException.class, () -> MapView.around("world", 0, 0).scale(8));
    }
}
