package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenHeads;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import Vystorm.vystorm_core.web.internal.clientproto.panel.Deadline;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelDocument;
import Vystorm.vystorm_core.web.internal.clientproto.panel.PanelSchema;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * Panel blocks (0.74.0, capabilities {@code panel-head}, {@code panel-outlined}, {@code panel-frame},
 * {@code panel-group-heading}, {@code panel-back}, {@code panel-form-rows}): every block pushed through the written
 * document, the shared schema and the screen layout, and the fallbacks.
 */
class PanelBlocksTest {
    static final UUID ALEX = UUID.fromString("3e4e3ab2-77ab-3e4f-9b1c-0c1f6c6d1f5a");

    /** Texts whose heads are marked, so the test sees which head a widget draws. */
    static final PanelScreenLayout.Texts TEXTS = new PanelScreenLayout.Texts() {
        @Override public Component close() { return Component.text("Close"); }
        @Override public Component page(int page, int pages) { return Component.text(page + "/" + pages); }
        @Override public Component scrollHint() { return Component.text("scroll"); }
        @Override public Object head(String playerId, String name) { return "head:" + playerId + ":" + name; }
        @Override public Component back() { return Component.text("Back"); }
    };

    static PanelScreenLayout.Result layout(Panel panel) {
        JsonObject raw = PanelTesting.render("t:p", panel, null);   // throws when the client or Core would refuse it
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        return PanelScreenLayout.layout(d, new PanelScreenLayout.View(), PanelScreenLayout.metrics(d.root(), 2.49, 1.4, 1.0), TEXTS, List.of(),
                PanelScreenLayout.listIds(raw), PanelScreenLayout.hints(raw));
    }

    static ScreenWidget labelled(PanelScreenLayout.Result r, String text) {
        return ScreenLayoutBlocksTest.labelled(r, text).orElseThrow(() -> new AssertionError("no widget " + text));
    }

    static Integer color(ScreenWidget w) {
        TextColor c = w.text() instanceof Component comp ? comp.color() : null;
        return c == null ? null : c.value();
    }

    static long edges(PanelScreenLayout.Result r, int argb) {
        return r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == argb).count();
    }

    static Ui.Button button(String id, String label) { return Ui.button(id).label(label).onClick(a -> Result.ok()); }

    /** A player page like the approved mock-up, with every new block once. */
    static Panel demo() {
        return Panel.page("Vystorm Control | Player: Alex").subtitle("Control > Players > Alex").icon(Ui.head(ALEX, "Alex"))
                .size(Panel.Size.LARGE).back("home", "")
                .children(Ui.row().gap(8).children(
                        Ui.col().card().grow(2).children(Ui.head(ALEX, "Alex").screenSize(64), Ui.heading("Alex"),
                                Ui.kv().valuesRight().row("Health", "14 / 20").row("Level", "23 (41 %)")),
                        Ui.col().grow(5).children(
                                Ui.heading("Moderation").group(),
                                Ui.grid(4).children(button("kick", "Kick...").danger().outlined(), button("ban", "Ban...").danger().outlined().selected(true),
                                        button("wl", "Whitelist: on"), button("mute", "Mute (Chat)...")),
                                Ui.col().frame("danger").children(Ui.heading("Ban Alex").level(3),
                                        Ui.row().gap(8).children(Ui.input("reason", "Reason").inline().value("Griefing at spawn").onChange((a, v) -> Result.ok()),
                                                Ui.select("dur", "Duration").inlineChips().option("1h", "1 h").option("7d", "7 days").value("7d").onChange((a, v) -> Result.ok())),
                                        Ui.text("ban list: Alex until 2026-12-04").code().caption("Runs:")),
                                Ui.section("Note").variant(Ui.Variant.ERROR).framed().children(Ui.text("Danger buttons ask once more.")),
                                Ui.badge("ok").color("ok").tinted())))
                .footer(button("copy", "Copy as command"), button("apply", "Ban Alex").primary())
                .footerNote("Last: /gamemode survival Alex").footerStatus("ok, 18:02 by Admin1", "ok");
    }

    @Test
    void givenDemoPage_whenWrittenForEveryRoute_thenTheSchemaAcceptsItAndTheDialogKeepsItsControls() {
        JsonObject raw = PanelTesting.render("t:p", demo(), null);
        PanelDocument d = PanelSchema.document(raw, Deadline.NONE);
        DialogDowngrade.Plan plan = DialogDowngrade.plan(d, Map.of(), 0, false);
        assertTrue(plan.capable(), plan.reason());
        List<String> inputs = plan.inputs().stream().map(DialogDowngrade.Input::elementId).toList();
        assertTrue(inputs.containsAll(List.of("reason", "dur")), "inline fields stay dialog inputs: " + inputs);
        List<String> buttons = plan.buttons().stream().map(DialogDowngrade.Button::elementId).toList();
        assertTrue(buttons.containsAll(List.of("kick", "ban", "apply")), "outlined and chosen buttons stay dialog buttons: " + buttons);
        PanelScreenLayout.Hints hints = PanelScreenLayout.hints(raw);
        assertEquals(new PanelScreenLayout.Act.Navigate("t:home", ""), hints.back(), "Back target with the panel's namespace");
        assertEquals(ALEX.toString(), hints.pageHead().id());
        assertEquals("ok, 18:02 by Admin1", hints.footerStatus().plainText());
        assertEquals("player_head", d.root().icon().base().id().replace("minecraft:", ""), "other routes see the plain head item");
    }

    @Test
    void givenHeads_whenLaidOut_thenCardAndTitleDrawTheSkinHeadAtTheirSize() {
        PanelScreenLayout.Result r = layout(demo());
        List<ScreenWidget> heads = r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.ICON
                && ("head:" + ALEX + ":Alex").equals(w.icon())).toList();
        assertEquals(2, heads.size(), "title icon and card face draw the player's head");
        double card = heads.stream().mapToDouble(ScreenWidget::width).max().orElseThrow();
        assertEquals(64 * 0.0042 * 1.4 * 0.76, card, 1e-6, "the card face is 64 GUI px");
        assertEquals(0.06, heads.stream().mapToDouble(ScreenWidget::width).min().orElseThrow(), 1e-9, "the title icon keeps its size");
    }

    @Test
    void givenHeadSources_whenResolved_thenOnlineSkinWinsThenTheCachedOneThenThePlainHead() {
        String url = "http://textures.minecraft.net/texture/abc123";
        Object online = PanelHeads.head(ALEX.toString(), "Alex", id -> url, id -> null);
        assertInstanceOf(ScreenHeads.Head.class, online);
        assertFalse(((ScreenHeads.Head) online).plain());
        Object cached = PanelHeads.head(ALEX.toString(), "Alex", id -> null, id -> url);
        assertEquals(online, cached, "a player who joined once keeps the skin from Core's known players");
        assertEquals(Material.PLAYER_HEAD, PanelHeads.head(ALEX.toString(), "Alex", id -> null, id -> null), "no skin: default face");
        assertEquals(Material.PLAYER_HEAD, PanelHeads.head(ALEX.toString(), "Alex", id -> "https://example.org/skin.png", id -> null),
                "an address of another host is never drawn");
        assertEquals(Material.PLAYER_HEAD, PanelHeads.head("not-a-uuid", "Alex", id -> url, id -> url));
        assertEquals(Material.PLAYER_HEAD, PanelHeads.head(ALEX.toString(), "Alex", id -> { throw new IllegalStateException(); }, id -> null));
    }

    @Test
    void givenOutlinedAndChosenButtons_whenLaidOut_thenDangerIsAFramedDarkButtonAndTheChosenOneIsGold() {
        PanelScreenLayout.Result r = layout(demo());
        ScreenWidget kick = labelled(r, "Kick..."), ban = labelled(r, "Ban...");
        assertEquals(PanelScreenLayout.OUTLINE_FILL, kick.fill(), "dark fill, not the filled red");
        assertEquals(PanelScreenLayout.BAD, color(kick), "red text");
        assertTrue(edges(r, 0xFF000000 | PanelScreenLayout.BAD) >= 4 + 4, "red frames around Kick and around the ban card");
        assertEquals(PanelScreenLayout.OUTLINE_CHOSEN, ban.fill());
        assertEquals(PanelScreenLayout.GOLD, color(ban), "the chosen outlined button is gold");
        PanelScreenLayout.Result plain = layout(Panel.page("t").children(Ui.row().children(button("d1", "1 day"), button("d7", "7 days").selected(true))));
        assertTrue(labelled(plain, "7 days").selected(), "a plain chosen button is drawn selected (gold)");
        assertFalse(labelled(plain, "1 day").selected());
    }

    @Test
    void givenFrameAndFramedSection_whenLaidOut_thenTheyHaveFullColouredFrames() {
        PanelScreenLayout.Result r = layout(Panel.page("t").size(Panel.Size.LARGE).children(
                Ui.col().frame("line").children(Ui.text("neutral")),
                Ui.section("Note").variant(Ui.Variant.ERROR).framed().children(Ui.text("red"))));
        long pageLines = edges(layout(Panel.page("t").size(Panel.Size.LARGE).children(Ui.text("x"))), PanelScreenLayout.LINE);   // header and footer lines
        assertEquals(pageLines + 4, edges(r, 0xFF000000 | (PanelScreenLayout.LINE & 0xFFFFFF)), "neutral frame: 4 edges in the line colour");
        assertEquals(4, edges(r, 0xFF000000 | PanelScreenLayout.BAD), "error section: 4 red edges");
        assertEquals(0, r.layout().widgets().stream().filter(w -> w.kind() == ScreenWidget.Kind.FILL && w.width() < 0.007
                && w.fill() == (0xFF000000 | PanelScreenLayout.BAD) && w.height() > 0.1 && w.u() > 0.05 && w.v() < 0).count());
        ScreenWidget red = labelled(r, "red"), neutral = labelled(r, "neutral");
        assertTrue(red.u() > 0.04 + 0.01 && neutral.u() > 0.04 + 0.01, "content keeps the card padding");
    }

    @Test
    void givenGroupHeadingAndBack_whenLaidOut_thenHeadingIsSmallGoldAndBackReplacesClose() {
        PanelScreenLayout.Result r = layout(demo());
        ScreenWidget group = labelled(r, "Moderation");
        assertEquals(PanelScreenLayout.GROUP_HEADING, group.height(), 1e-9);
        assertTrue(group.height() < 0.046, "smaller than heading level 3");
        assertEquals(PanelScreenLayout.GOLD, color(group));
        ScreenWidget back = labelled(r, "Back");
        assertEquals(ScreenRuntime.BACK_ID, back.id(), "Core's runtime still takes a parent screen first");
        assertEquals(new PanelScreenLayout.Act.Navigate("t:home", ""), r.acts().get(ScreenRuntime.BACK_ID));
        assertTrue(ScreenLayoutBlocksTest.labelled(r, "Close").isEmpty(), "Back takes Close's place");
        assertTrue(r.acts().values().stream().noneMatch(a -> a instanceof PanelScreenLayout.Act.Close));
    }

    @Test
    void givenFormRows_whenLaidOut_thenValuesSitRightAndLabelsBesideTheirFields() {
        PanelScreenLayout.Result r = layout(demo());
        ScreenWidget value = labelled(r, "14 / 20"), key = labelled(r, "Health");
        assertEquals(ScreenWidget.Align.END, value.align(), "values right-aligned");
        assertEquals(key.v(), value.v(), 1e-9);
        ScreenWidget reason = labelled(r, "Reason"), field = labelled(r, "Griefing at spawn");
        assertEquals(reason.v(), field.v(), 1e-9, "label and field on one row");
        assertTrue(field.u() >= reason.u() + reason.width() - 1e-9);
        ScreenWidget duration = labelled(r, "Duration"), chip = labelled(r, "7 days");
        assertEquals(duration.v(), chip.v(), 1e-9, "chips beside their label");
        assertTrue(chip.selected());
        ScreenWidget runs = labelled(r, "Runs:"), code = labelled(r, "ban list: Alex until 2026-12-04");
        assertTrue(code.u() > runs.u() + runs.width() - 1e-9, "the caption sits left of the code box");
        assertEquals(PanelScreenLayout.MUTED, color(runs));
        assertTrue(r.layout().widgets().stream().anyMatch(w -> w.kind() == ScreenWidget.Kind.FILL && w.fill() == PanelScreenLayout.CODE_BOX
                && w.u() >= runs.u() + runs.width() - 1e-9 && w.u() <= code.u()), "the inset box starts after the caption");
        ScreenWidget ok = labelled(r, "ok");
        assertEquals(PanelScreenLayout.TINT_FILL, ok.fill());
        assertEquals(PanelScreenLayout.OK, color(ok));
        ScreenWidget note = labelled(r, "Last: /gamemode survival Alex"), status = labelled(r, "ok, 18:02 by Admin1");
        assertEquals(PanelScreenLayout.OK, color(status), "status segment in its colour");
        assertTrue(status.u() >= note.u() + note.width() - 1e-9, "right after the note");
        assertEquals(note.v(), status.v(), 1e-9);
        assertTrue(status.u() + status.width() <= labelled(r, "Copy as command").u() + 1e-9, "left of the bar's buttons");
    }

    @Test
    void givenBoldTitle_whenItsWidthIsEstimated_thenEveryBoldGlyphCountsOnePixelMore() {
        Component title = Component.text("Vystorm Control").decorate(TextDecoration.BOLD);
        assertEquals(ScreenRuntime.textWidth("Vystorm Control") + 14, ScreenRuntime.textWidth(title), "14 glyphs, the space not");
        Component mixed = Component.text("A ").append(Component.text("bc").decorate(TextDecoration.BOLD)).append(Component.text("d"));
        assertEquals(ScreenRuntime.textWidth("A bcd") + 2, ScreenRuntime.textWidth(mixed));
        Component inherited = Component.text("").decorate(TextDecoration.BOLD).append(Component.text("xy")).append(Component.text("z").decoration(TextDecoration.BOLD, false));
        assertEquals(ScreenRuntime.textWidth("xyz") + 2, ScreenRuntime.textWidth(inherited), "children inherit bold unless they turn it off");
    }
}
