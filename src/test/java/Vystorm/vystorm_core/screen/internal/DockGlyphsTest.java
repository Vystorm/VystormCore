package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.screen.DockColor;
import Vystorm.vystorm_core.screen.DockLine;
import Vystorm.vystorm_core.screen.DockSide;
import Vystorm.vystorm_core.screen.DockTarget;
import Vystorm.vystorm_core.screen.DockView;
import Vystorm.vystorm_core.screen.HudCard;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

class DockGlyphsTest {
    /** Stands in for an item sprite (an object component advances 9 px). */
    static final Component ICON = Component.translatable("icon");

    /** Pen movement of one title piece, as the client computes it. */
    static int advance(Component piece) {
        if (piece instanceof net.kyori.adventure.text.TranslatableComponent) return HudGlyphs.ICON_ADVANCE;
        TextComponent text = (TextComponent) piece;
        if (text.font() == null) return HudGlyphs.width(text.content());
        int px = 0;
        for (char c : text.content().toCharArray()) {
            if (c >= HudGlyphs.SPACE_NEG && c < HudGlyphs.SPACE_NEG + 9) px -= 1 << (c - HudGlyphs.SPACE_NEG);
            else if (c >= HudGlyphs.SPACE_POS && c < HudGlyphs.SPACE_POS + 8) px += 1 << (c - HudGlyphs.SPACE_POS);
            else if (c == DockGlyphs.BG || c == DockGlyphs.STRIP_GLYPH) px += 9;
            else if (c >= DockGlyphs.BAR0 && c < DockGlyphs.BAR0 + DockGlyphs.BAR_PIECES) px += (1 << (c - DockGlyphs.BAR0)) + 1;
            else fail("unknown glyph " + Integer.toHexString(c));
        }
        return px;
    }

    /** One row = the children of one appended row component. */
    static List<Component> rows(Component title) { return title.children(); }

    static int net(Component row) {
        int px = 0;
        for (Component piece : row.children()) px += advance(piece);
        return px;
    }

    static DockGlyphs.Block block(DockSide side, int top, int slots, DockLine... lines) {
        return new DockGlyphs.Block(side, top, DockGlyphs.rows(slots), DockGlyphs.strips(slots), List.of(lines), false);
    }

    @Test
    void givenTiles_whenComposed_thenEveryRowEndsWhereItStartedSoTheTitleIsCentredAtTheOrigin() {
        Component title = DockGlyphs.title(List.of(
                block(DockSide.RIGHT, 0, 2, DockLine.text("Find the old mine", DockColor.GOLD).right("2/5", DockColor.MUTED),
                        DockLine.progress(0.4, DockColor.GREEN, "40 %"), DockLine.empty().icon("x").then("with icon", DockColor.AQUA)),
                block(DockSide.LEFT, 40, 1, DockLine.text("left", DockColor.TEXT))), o -> ICON);
        assertFalse(rows(title).isEmpty());
        for (Component row : rows(title)) assertEquals(0, net(row), "row must move the pen back: " + row);
    }

    @Test
    void givenTiles_whenComposed_thenMarkersSidesAndRowPositionsAreInTheColour() {
        Component title = DockGlyphs.title(List.of(block(DockSide.RIGHT, 22, 2, DockLine.text("a", DockColor.GOLD)),
                block(DockSide.LEFT, 40, 1, DockLine.text("b", DockColor.PINK))), o -> null);
        List<Component> rows = rows(title);
        // right tile of 2 slots: 4 rows + 1 strip; left tile of 1 slot: 2 rows
        assertEquals(4 + 1 + 2, rows.size());
        int[] expectedY = { 22, 32, 42, 52, 62, 40, 50 };
        for (int i = 0; i < rows.size(); i++) {
            for (Component piece : rows.get(i).children()) {
                TextColor c = piece.color();
                assertNotNull(c);
                assertEquals(i < 5 ? DockGlyphs.RIGHT_MARKER : DockGlyphs.LEFT_MARKER, c.red(), "marker of row " + i);
                assertEquals(expectedY[i], c.green(), "y of row " + i);
            }
        }
        Component textA = rows.get(0).children().stream().filter(p -> p instanceof TextComponent t && "a".equals(t.content())).findFirst().orElseThrow();
        assertEquals(DockColor.GOLD.palette(), textA.color().blue());
        Component textB = rows.get(5).children().stream().filter(p -> p instanceof TextComponent t && "b".equals(t.content())).findFirst().orElseThrow();
        assertEquals(DockColor.PINK.palette(), textB.color().blue());
    }

    @Test
    void givenRightPieces_whenComposed_thenTheyEndAtTheRightPadding() {
        List<DockGlyphs.Run> runs = DockGlyphs.row(DockLine.text("Mining", DockColor.TEXT).right("Lv 42", DockColor.MUTED), o -> null);
        int pen = 0;
        for (DockGlyphs.Run run : runs) {
            pen += run.advance();
            if ("Lv 42".equals(run.content())) assertEquals(DockGlyphs.WIDTH - DockGlyphs.PAD, pen);
        }
    }

    @Test
    void givenTooLongText_whenComposed_thenItIsCutWithDotsInsideTheTile() {
        String longText = "A very long chat line that would never fit into a dock tile at all";
        List<DockGlyphs.Run> runs = DockGlyphs.row(DockLine.text(longText, DockColor.TEXT).right("3", DockColor.MUTED), o -> null);
        int pen = DockGlyphs.advance(runs);
        assertTrue(pen <= DockGlyphs.WIDTH - DockGlyphs.PAD, "width " + pen);
        String drawn = (String) runs.get(1).content();
        assertTrue(drawn.endsWith(".."), drawn);
        assertTrue(DockGlyphs.cut("Hello", 2).isEmpty());
        assertEquals("ab..", DockGlyphs.cut("abcdef", HudGlyphs.width("ab..")));
    }

    @Test
    void givenABar_whenBuilt_thenFilledAndEmptyPartsAddUpToItsWidthInPixels() {
        for (double share : new double[] { 0, 0.33, 0.5, 1 }) {
            List<DockGlyphs.Run> bar = DockGlyphs.bar(share, DockColor.GREEN.palette(), 96);
            assertEquals(96, DockGlyphs.advance(bar));
            int glyphs = 0;
            for (DockGlyphs.Run run : bar) glyphs += advance(Component.text(((DockGlyphs.Glyphs) run.content()).text()).font(net.kyori.adventure.key.Key.key(DockGlyphs.FONT)));
            assertEquals(96, glyphs, "pen movement of the glyphs for " + share);
            if (share > 0) assertEquals(DockColor.GREEN.palette(), bar.getFirst().palette());
            if (share < 1) assertEquals(HudGlyphs.EMPTY, bar.getLast().palette());
        }
    }

    @Test
    void givenSlots_whenSpanned_thenRowsAndStripsFillTheSlotPitch() {
        for (int slots = 1; slots <= 4; slots++) {
            int height = DockGlyphs.rows(slots) * DockGlyphs.LINE + DockGlyphs.strips(slots) * DockGlyphs.STRIP;
            assertEquals(slots * DockGlyphs.SLOT - (DockGlyphs.SLOT - 2 * DockGlyphs.LINE), height, "slots " + slots);
        }
    }

    @Test
    void givenAHudCard_whenTurnedIntoLines_thenTitleValueBarAndFooterAreKept() {
        List<DockLine> lines = DockGlyphs.card(HudCard.of(null, "Mining", "Lv 42", 0.63, "340 / 540 XP").withFooter("+12 XP"));
        assertEquals(3, lines.size());
        assertEquals("Lv 42", ((DockLine.Text) lines.get(0).right().getFirst()).text());
        assertInstanceOf(DockLine.Bar.class, lines.get(1).left().getFirst());
        assertEquals(DockColor.GREEN, ((DockLine.Text) lines.get(2).left().getFirst()).colour());
        assertEquals(2, DockGlyphs.card(HudCard.of(null, "Mining", null, -1, "text")).size());
    }

    @Test
    void givenATarget_whenTurnedIntoLines_thenHealthColourFollowsTheShareAndArmourIsOptional() {
        List<DockLine> hurt = DockGlyphs.target(DockTarget.of("Zombie", null, 4, 20, 2), "Armor");
        assertEquals(3, hurt.size());
        assertEquals(DockColor.RED, ((DockLine.Bar) hurt.get(1).left().getFirst()).colour());
        assertEquals(" 4 / 20", ((DockLine.Text) hurt.get(1).left().get(1)).text());
        assertEquals(" Armor 2", ((DockLine.Text) hurt.get(2).left().get(1)).text());
        assertEquals(2, DockGlyphs.target(DockTarget.of("Cow", null, 10, 10, 0), "Armor").size());
        assertEquals(" 7.5 / 20", ((DockLine.Text) DockGlyphs.target(DockTarget.of("x", null, 7.5, 20, 0), "A").get(1).left().get(1)).text());
    }

    @Test
    void givenAColouredComponent_whenReadAsALine_thenEachTextKeepsItsNearestDockColour() {
        DockLine line = DockLine.of(Component.text("[G] ", NamedTextColor.GOLD).append(Component.text("Bob", NamedTextColor.AQUA))
                .append(Component.text(": hi")));
        List<String> texts = new ArrayList<>();
        for (DockLine.Piece p : line.left()) texts.add(((DockLine.Text) p).text() + "=" + ((DockLine.Text) p).colour());
        assertEquals(List.of("[G] =ORANGE", "Bob=AQUA", ": hi=ORANGE"), texts, "children inherit the parent colour");
        assertEquals(DockColor.WHITE, DockColor.nearest(0xFEFEFE));
        assertEquals(DockColor.TEXT, DockColor.of(null, DockColor.TEXT));
    }

    @Test
    void givenTheFont_whenRead_thenEveryBitmapHasAnAscentWithinItsHeight() {
        JsonObject font = JsonParser.parseString(DockGlyphs.fontJson()).getAsJsonObject();
        int bitmaps = 0;
        for (var provider : font.getAsJsonArray("providers")) {
            JsonObject p = provider.getAsJsonObject();
            if (!"bitmap".equals(p.get("type").getAsString())) continue;
            bitmaps++;
            assertTrue(p.get("ascent").getAsInt() <= p.get("height").getAsInt(), "the client refuses ascent > height: " + p);
        }
        assertEquals(2 + DockGlyphs.BAR_PIECES, bitmaps);
        var files = ScreenShader.packFiles();
        assertTrue(files.containsKey("assets/vystorm_screens/font/dock.json"));
        for (int i = 0; i < DockGlyphs.BAR_PIECES; i++) assertTrue(files.containsKey("assets/vystorm_screens/textures/dock_bar" + (1 << i) + ".png"));
    }

    @Test
    void givenTheShader_thenBothDockMarkersAreHandledAndTheDockWidthMatches() throws Exception {
        String shader;
        try (var in = DockGlyphsTest.class.getClassLoader().getResourceAsStream("screens/text.vsh")) {
            shader = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        assertTrue(shader.contains("vystormHud.r == 2 || vystormHud.r == 3"));
        assertTrue(shader.contains("4.0 - " + DockGlyphs.WIDTH + ".0"));
        assertTrue(shader.contains("vystormDockColor(vystormHud.b)"));
    }

    @Test
    void givenAnEmptyView_thenItCountsAsEmpty() {
        assertTrue(DockView.EMPTY.isEmpty());
        assertFalse(DockView.of(DockLine.empty()).isEmpty());
    }

    @Test
    void givenATwoSlotTileWithThreeLines_thenNoEmptyFourthRowIsDrawn() {
        var lines = List.of(DockLine.text("a", DockColor.TEXT), DockLine.text("b", DockColor.TEXT), DockLine.text("c", DockColor.TEXT));
        var block = DockGlyphs.blockFor(DockSide.RIGHT, 0, 2, lines, false);
        assertEquals(3, block.rows());
        assertEquals(0, block.strips());
    }

    @Test
    void givenATileThatFillsAllRows_thenItKeepsItsGapStrips() {
        var lines = List.of(DockLine.text("a", DockColor.TEXT), DockLine.text("b", DockColor.TEXT), DockLine.text("c", DockColor.TEXT), DockLine.text("d", DockColor.TEXT));
        var block = DockGlyphs.blockFor(DockSide.RIGHT, 0, 2, lines, false);
        assertEquals(4, block.rows());
        assertEquals(DockGlyphs.strips(2), block.strips());
        assertEquals(1, DockGlyphs.blockFor(DockSide.LEFT, 0, 1, List.of(), false).rows());
    }
}
