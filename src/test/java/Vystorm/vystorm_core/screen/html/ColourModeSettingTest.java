package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.html.internal.HtmlColourMode;
import Vystorm.vystorm_core.screen.html.internal.MapModeEncoder;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class ColourModeSettingTest {
    @Test
    void parseAcceptsThreeValuesCaseInsensitive() {
        assertEquals(HtmlColourMode.PALETTE, HtmlColourMode.parse("palette"));
        assertEquals(HtmlColourMode.TRUECOLOR, HtmlColourMode.parse(" TrueColor "));
        assertEquals(HtmlColourMode.MAP, HtmlColourMode.parse("MAP"));
        assertTrue(HtmlColourMode.known("truecolor"));
    }

    @Test
    void unknownFallsBackToPalette() {
        assertEquals(HtmlColourMode.PALETTE, HtmlColourMode.parse("rainbow"));
        assertEquals(HtmlColourMode.PALETTE, HtmlColourMode.parse(null));
        assertFalse(HtmlColourMode.known("rainbow"));
    }

    @Test
    void configDefaultIsPaletteAndExplained() throws Exception {
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            YamlConfiguration config = YamlConfiguration.loadConfiguration(new java.io.StringReader(text));
            assertEquals("palette", config.getString("screens.html.colour-mode"));
            int at = text.indexOf("colour-mode:");
            String comment = text.substring(Math.max(0, at - 900), at);
            for (String value : new String[] {"palette", "truecolor", "map"}) assertTrue(comment.contains(value), "comment explains " + value);
        }
    }

    @Test
    void playersWithoutCanvasAlwaysGetMapColours() {
        for (HtmlColourMode mode : HtmlColourMode.values())
            assertInstanceOf(MapModeEncoder.class, mode.encoderFor(false));
        assertInstanceOf(MapModeEncoder.class, HtmlColourMode.MAP.encoderFor(true));
    }

    @Test
    void playersWithCanvasGetTheConfiguredFormat() {
        assertInstanceOf(Vystorm.vystorm_core.screen.html.internal.PaletteEncoder.class, HtmlColourMode.PALETTE.encoderFor(true));
        assertInstanceOf(Vystorm.vystorm_core.screen.html.internal.TrueColorEncoder.class, HtmlColourMode.TRUECOLOR.encoderFor(true));
    }

    @Test
    void trueColourOnlyFor26_2ClientsBecauseOnlyTheyGetTheShader() {
        assertInstanceOf(Vystorm.vystorm_core.screen.html.internal.PaletteEncoder.class, HtmlColourMode.PALETTE.encoderFor(true, 88));
        assertInstanceOf(MapModeEncoder.class, HtmlColourMode.PALETTE.encoderFor(true, 84), "26.1 has no decoder");
        assertInstanceOf(MapModeEncoder.class, HtmlColourMode.TRUECOLOR.encoderFor(true, 97), "26.3 has no decoder");
        assertInstanceOf(Vystorm.vystorm_core.screen.html.internal.TrueColorEncoder.class, HtmlColourMode.TRUECOLOR.encoderFor(true, -1), "unknown client: server version decides (here 26.2)");
    }
}
