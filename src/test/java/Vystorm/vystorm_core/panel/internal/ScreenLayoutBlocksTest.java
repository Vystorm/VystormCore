package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelLimits;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

/** Screen layout building blocks (0.74.0, capability {@code screen-layout}): the layout maths on Vystorm Screens and the fallbacks. */
class ScreenLayoutBlocksTest {

    static PanelScreenLayout.Result layout(Panel panel, PanelScreenLayout.View view) {
        JsonObject raw = PanelTesting.render("t:p", panel, null);
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        return PanelScreenLayout.layout(d, view, PanelScreenLayout.metrics(d.root(), 2.49, 1.4, 1.0), PanelScreenLayoutTest.TEXTS, List.of(),
                PanelScreenLayout.listIds(raw), PanelScreenLayout.hints(raw));
    }

    static String text(ScreenWidget w) {
        return w.text() instanceof Component c ? PanelScreenLayout.plain(c) : String.valueOf(w.text());
    }

    static Optional<ScreenWidget> labelled(PanelScreenLayout.Result r, String text) {
        return r.layout().widgets().stream().filter(w -> text(w).equals(text)).findFirst();
    }

    static Ui.Button button(String id, String label) { return Ui.button(id).label(label).onClick(a -> Result.ok()); }

    static Ui.Box rows(int n, int selected) {
        Ui.Box list = Ui.col().id("list").gap(2).scrollY(120);
        for (int i = 0; i < n; i++)
            list.child(Ui.row().id("row-" + i).listRow(i == selected).children(button("sel-" + i, "Rule " + i).ghost(),
                    Ui.toggle("v-" + i, " ").asSwitch().value(i % 2 == 0).onChange((a, v) -> Result.ok())));
        return list;
    }

    @Test
    void givenRowOfTwoGrowingColumns_whenLaidOut_thenTheySplitTheWidthByTheirWeights() {
        Panel p = Panel.page("Rules").size(Panel.Size.LARGE).children(Ui.row().gap(8).children(
                Ui.col().grow(3).children(button("left", "Left").fill()),
                Ui.col().card().grow(2).children(button("right", "Right").fill())));
        PanelScreenLayout.Result r = layout(p, new PanelScreenLayout.View());
        ScreenWidget left = labelled(r, "Left").orElseThrow(), right = labelled(r, "Right").orElseThrow();
        double inner = 2.25 - 2 * 0.04, gap = 8 * 0.0042;
        assertEquals((inner - gap) * 3 / 5, left.width(), 1e-6, "left column takes 3 of 5 parts");
        assertTrue(right.u() > left.u() + left.width(), "right column starts after the left one");
        assertTrue(r.layout().widgets().stream().anyMatch(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == PanelScreenLayout.CARD_PANE
                && w.u() < right.u() && w.u() + w.width() > right.u() + right.width()), "the card pane is drawn behind the right column");
        assertEquals(left.v() + 0.02 * 1.0, right.v(), 1e-6, "card padding moves the right content down by 0.02");
    }

    @Test
    void givenScrollingListWithSelectedRowFarDown_whenLaidOut_thenOnlyWholeRowsInTheRegionShowAndTheSelectedOneIsInView() {
        PanelScreenLayout.View view = new PanelScreenLayout.View();
        PanelScreenLayout.Result r = layout(Panel.page("Rules").size(Panel.Size.LARGE).children(rows(30, 20)), view);
        assertTrue(labelled(r, "Rule 20").isPresent(), "the selected row is scrolled into view");
        assertTrue(labelled(r, "Rule 0").isEmpty(), "rows above the window are left out");
        assertEquals(0, r.maxScroll(), 1e-9, "the page itself does not scroll: the list scrolls inside its region");
        double region = 120 * 0.0042;
        double top = r.layout().widgets().stream().filter(w -> text(w).startsWith("Rule ")).mapToDouble(ScreenWidget::v).min().orElseThrow();
        double bottom = r.layout().widgets().stream().filter(w -> text(w).startsWith("Rule ")).mapToDouble(w -> w.v() + w.height()).max().orElseThrow();
        assertTrue(bottom - top <= region + 1e-6, "every shown row lies inside the region height");
        assertTrue(r.regionMax().get("list") > 0);
        ScreenWidget sel = labelled(r, "Rule 20").orElseThrow();
        assertEquals("list", r.regionOf().get(sel.id()));
        assertEquals("list", PanelScreens.regionFor(r, sel.id()), "the wheel over a row moves the list");
        assertEquals("list", PanelScreens.regionFor(r, null), "the only region of a page that does not scroll takes the wheel anywhere");
        long gold = r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == (0xFF000000 | PanelScreenLayout.GOLD)).count();
        assertTrue(gold >= 4, "the selected row has a gold outline (4 edges)");

        view.regions.put("list", 0.0);   // the player scrolled back to the top: the same selection does not pull it down again
        PanelScreenLayout.Result back = layout(Panel.page("Rules").size(Panel.Size.LARGE).children(rows(30, 20)), view);
        assertTrue(labelled(back, "Rule 0").isPresent());
        assertTrue(labelled(back, "Rule 20").isEmpty());
    }

    @Test
    void givenFooterNoteAndButtons_whenThePageScrolls_thenHeaderAndBottomBarStayFixed() {
        Panel p = Panel.page("Rules").subtitle("Control > World > Game rules").size(Panel.Size.LARGE);
        for (int i = 0; i < 60; i++) p.child(Ui.text("Line " + i));
        p.footer(button("copy", "Copy as command"), button("discard", "Discard"), button("apply", "Apply 1 change").primary())
                .footerNote("Last: spawn_patrols true -> false");
        PanelScreenLayout.View view = new PanelScreenLayout.View();
        PanelScreenLayout.Result top = layout(p, view);
        view.scroll = 1.0;
        PanelScreenLayout.Result down = layout(p, view);
        assertTrue(top.maxScroll() > 0);
        for (PanelScreenLayout.Result r : List.of(top, down)) {
            ScreenWidget note = labelled(r, "Last: spawn_patrols true -> false").orElseThrow();
            ScreenWidget copy = labelled(r, "Copy as command").orElseThrow(), apply = labelled(r, "Apply 1 change").orElseThrow();
            assertTrue(note.u() + note.width() <= copy.u() + 1e-9, "the note stays left of the buttons");
            assertEquals(note.v(), copy.v(), 1e-6, "note and buttons share the bottom bar");
            assertTrue(note.v() > r.layout().height() - 0.2, "the bar is at the bottom");
            assertEquals(0xF0E3B04B, apply.fill(), "primary button gold");
            assertEquals(ScreenWidget.FILL_AUTO, copy.fill(), "secondary button keeps the slate button colour");
            assertTrue(labelled(r, "Close").isPresent());
        }
        assertEquals(labelled(top, "Apply 1 change").orElseThrow().v(), labelled(down, "Apply 1 change").orElseThrow().v(), 1e-9);
    }

    @Test
    void givenSolidBadgeChipsAndCode_whenLaidOut_thenChipsAreFilledAndOptionsWrap() {
        Ui.Select cats = Ui.select("cat", " ").chips().value("drops").onChange((a, v) -> Result.ok());
        for (String c : List.of("All", "Favourites 4", "Recent", "Mobs", "Spawning", "Player", "Drops", "World", "Chat", "Other", "Extra one", "Extra two"))
            cats.option(c.toLowerCase().replace(' ', '-'), c);
        Panel p = Panel.page("Rules").size(Panel.Size.SMALL).children(cats, Ui.badge("pending").color("#e3b341").solid(),
                Ui.badge("changed").color("#d9893b"), Ui.text("/gamerule spawn_phantoms false").code(), Ui.text("spawn_phantoms").small());
        PanelScreenLayout.Result r = layout(p, new PanelScreenLayout.View());
        List<ScreenWidget> chips = r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.BUTTON && r.acts().get(w.id()) instanceof PanelScreenLayout.Act.Action a
                && a.elementId().equals("cat")).toList();
        assertEquals(12, chips.size(), "every option is a chip, also past 8");
        assertTrue(chips.stream().map(ScreenWidget::v).distinct().count() > 1, "chips wrap to a second line on a small page");
        assertEquals(1, chips.stream().filter(ScreenWidget::selected).count());
        assertEquals("Drops", text(chips.stream().filter(ScreenWidget::selected).findFirst().orElseThrow()));
        ScreenWidget pending = labelled(r, "pending").orElseThrow(), changed = labelled(r, "changed").orElseThrow();
        assertEquals(0xF0E3B341, pending.fill(), "solid chip filled with its colour");
        assertEquals(PanelScreenLayout.RAISE, changed.fill(), "plain badge unchanged");
        ScreenWidget code = labelled(r, "/gamerule spawn_phantoms false").orElseThrow();
        assertTrue(r.layout().widgets().stream().anyMatch(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == PanelScreenLayout.CODE_BOX && w.v() <= code.v() + 1e-9));
        assertEquals(0.034, labelled(r, "spawn_phantoms").orElseThrow().height(), 1e-9, "small text uses the small line height");
    }

    @Test
    void givenSwitchAndCompactNumberInAListRow_whenLaidOut_thenTheySitAtTheRightEdgeAndSendTheirValues() {
        Panel p = Panel.page("Rules").size(Panel.Size.LARGE).children(Ui.col().children(
                Ui.row().id("r1").listRow(false).children(Ui.col().gap(1).children(Ui.text("Spawn mobs"), Ui.text("spawn_mobs").small()),
                        Ui.toggle("mobs", " ").asSwitch().value(true).onChange((a, v) -> Result.ok())),
                Ui.row().id("r2").listRow(false).children(Ui.col().children(Ui.text("Respawn radius"), Ui.text("respawn_radius").small()),
                        Ui.number("radius", " ").compact().range(0, 100, 1).value(10).onChange((a, v) -> Result.ok()))));
        PanelScreenLayout.Result r = layout(p, new PanelScreenLayout.View());
        double right = 2.25 - 0.04 - 0.014;
        PanelScreenLayout.Act.Action flip = r.acts().values().stream().filter(a -> a instanceof PanelScreenLayout.Act.Action x && x.elementId().equals("mobs"))
                .map(PanelScreenLayout.Act.Action.class::cast).findFirst().orElseThrow();
        assertEquals(PanelLimits.KIND_CHANGE, flip.kind());
        assertEquals("false", flip.value(), "a switched-on switch sends false");
        assertTrue(r.layout().widgets().stream().anyMatch(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == PanelScreenLayout.SWITCH_ON
                && Math.abs(w.u() + w.width() - right) < 1e-6), "the green track ends at the row's right edge");
        ScreenWidget plus = labelled(r, "+").orElseThrow(), value = labelled(r, "10").orElseThrow();
        assertEquals(right, plus.u() + plus.width(), 1e-6);
        assertTrue(value.u() < plus.u());
        List<String> values = r.acts().values().stream().filter(a -> a instanceof PanelScreenLayout.Act.Action x && x.elementId().equals("radius"))
                .map(a -> ((PanelScreenLayout.Act.Action) a).value()).sorted().toList();
        assertEquals(List.of("11", "9"), values);
        ScreenWidget name = labelled(r, "Spawn mobs").orElseThrow(), id = labelled(r, "spawn_mobs").orElseThrow();
        assertEquals(name.v() + 0.042 + 0.0042, id.v(), 1e-6, "the id sits under the name (one-pixel gap)");
    }

    @Test
    void givenEveryBlock_whenRenderedForOtherRoutes_thenTheSchemaAcceptsItAndTheDialogKeepsTheControls() {
        Ui.Select cats = Ui.select("cat", "Category").chips().value("all").option("all", "All").option("mobs", "Mobs").onChange((a, v) -> Result.ok());
        Panel p = Panel.page("Rules").size(Panel.Size.LARGE).children(Ui.row().bar().children(cats), Ui.row().gap(8).children(
                        rows(5, 1).grow(3),
                        Ui.col().card().grow(2).children(Ui.heading("Spawn phantoms"), Ui.text("spawn_phantoms").small(), Ui.badge("pending").solid(),
                                Ui.number("n", "Radius").compact().range(0, 10, 1).value(3).onChange((a, v) -> Result.ok()), Ui.text("/gamerule x").code())))
                .footer(button("apply", "Apply").primary()).footerNote("Last: none");
        JsonObject raw = PanelTesting.render("t:p", p, null);   // throws when the client or Core would refuse it
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        DialogDowngrade.Plan plan = DialogDowngrade.plan(d, java.util.Map.of(), 0, false);
        List<String> inputs = plan.inputs().stream().map(DialogDowngrade.Input::elementId).toList();
        assertTrue(inputs.containsAll(List.of("cat", "v-0", "v-4", "n")), "chips, switches and compact numbers stay dialog inputs: " + inputs);
        assertTrue(plan.buttons().stream().anyMatch(b -> "apply".equals(b.elementId())));
        assertEquals("Last: none", PanelScreenLayout.hints(raw).footerNote().plainText());
        assertEquals("solid", PanelScreenLayout.hints(raw).byId().values().stream().filter(h -> "solid".equals(h.look())).findFirst().orElseThrow().look());
    }
    @Test
    void givenRowTargetButton_whenLaidOut_thenTheWholeRowSelectsAndTheSwitchStaysOnTop() {
        Panel p = Panel.page("Rules").size(Panel.Size.LARGE).children(Ui.row().id("r").listRow(true).children(
                button("pick", "Spawn phantoms").rowTarget(), Ui.col().gap(1).children(Ui.text("Spawn phantoms"), Ui.text("spawn_phantoms").small()),
                Ui.toggle("v", " ").asSwitch().value(false).onChange((a, v) -> Result.ok())));
        PanelScreenLayout.Result r = layout(p, new PanelScreenLayout.View());
        ScreenWidget row = r.layout().widgets().stream().filter(w -> r.acts().get(w.id()) instanceof PanelScreenLayout.Act.Action a && a.elementId().equals("pick"))
                .findFirst().orElseThrow();
        assertEquals(2.25 - 2 * 0.04, row.width(), 1e-6, "the row button spans the whole row");
        assertEquals("", text(row), "its label is not drawn on the screen");
        assertTrue(labelled(r, "Spawn phantoms").isPresent());
        ScreenLayoutBlocksTest.class.getName();
        ScreenWidget sw = r.layout().widgets().stream().filter(w -> r.acts().get(w.id()) instanceof PanelScreenLayout.Act.Action a && a.elementId().equals("v")).findFirst().orElseThrow();
        double cu = sw.u() + sw.width() - 0.01 - r.layout().width() / 2, cv = r.layout().height() / 2 - (sw.v() + sw.height() / 2);
        assertEquals(sw.id(), r.layout().hit(cu, cv).orElseThrow().id(), "the switch is hit, not the row");
        double lu = row.u() + 0.3 - r.layout().width() / 2, lv = r.layout().height() / 2 - (row.v() + row.height() / 2);
        assertEquals(row.id(), r.layout().hit(lu, lv).orElseThrow().id(), "elsewhere the row is hit");
    }
}
