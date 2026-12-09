package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.chat.ChatLook;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

class ChatLookPackTest {
    private final Map<String, byte[]> files = ChatLookPack.packFiles();

    private String file(String path) { return new String(files.get(path), StandardCharsets.UTF_8); }

    /** Advance of a string in the chat look font: bar 2 + 1, chip 2^i + 1, spaces as named. */
    static int advance(String glyphs) {
        int pen = 0;
        for (char c : glyphs.toCharArray()) {
            if (c == ChatLookPack.BAR) pen += ChatLookPack.BAR_WIDTH + 1;
            else if (c >= ChatLookPack.CHIP0 && c < ChatLookPack.CHIP0 + ChatLookPack.CHIP_PIECES) pen += (1 << (c - ChatLookPack.CHIP0)) + 1;
            else if (c >= ChatLookPack.SPACE_NEG && c < ChatLookPack.SPACE_NEG + 9) pen -= 1 << (c - ChatLookPack.SPACE_NEG);
            else if (c >= ChatLookPack.SPACE_POS && c < ChatLookPack.SPACE_POS + 9) pen += 1 << (c - ChatLookPack.SPACE_POS);
            else fail("unexpected glyph " + Integer.toHexString(c));
        }
        return pen;
    }

    @Test void givenPack_thenBaseShadersOverlayShadersFontAndTexturesExist() {
        for (String path : new String[] { "assets/minecraft/shaders/core/gui.vsh", "assets/minecraft/shaders/core/gui.fsh",
                ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.vsh", ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.fsh",
                ScreenShader.OVERLAY_26_4 + "/assets/minecraft/shaders/core/gui.vsh", ScreenShader.OVERLAY_26_4 + "/assets/minecraft/shaders/core/gui.fsh",
                "assets/vystorm_chat/font/chat.json", "assets/vystorm_chat/textures/bar.png", "assets/vystorm_chat/textures/chip128.png" })
            assertTrue(files.containsKey(path), path);
        assertFalse(files.containsKey("assets/minecraft/shaders/core/text.vsh"), "text.vsh belongs to vystorm_screens");
    }

    @Test void given263Overlay_thenVanillaDeclarationsAndNoMojImport() {
        String vsh = file(ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.vsh");
        String fsh = file(ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.fsh");
        // the vanilla 26.3 core/gui.vsh / gui.fsh declare these (client 26.3)
        assertTrue(vsh.startsWith("#version 330\n#extension GL_ARB_separate_shader_objects : require\n"));
        assertTrue(vsh.contains("layout(location = 0) in vec3 Position;"));
        assertTrue(vsh.contains("layout(location = 1) in vec4 Color;"));
        assertTrue(vsh.contains("layout(location = 0) out vec4 vertexColor;"));
        assertTrue(fsh.contains("layout(location = 0) in vec4 vertexColor;"));
        assertTrue(fsh.contains("layout(location = 0) out vec4 fragColor;"));
        // our own varyings at the same locations on both sides
        assertTrue(vsh.contains("layout(location = 1) out vec4 vystormChat;") && fsh.contains("layout(location = 1) in vec4 vystormChat;"));
        assertTrue(vsh.contains("layout(location = 2) out vec2 vystormGui;") && fsh.contains("layout(location = 2) in vec2 vystormGui;"));
        assertFalse(vsh.contains("#moj_import") || fsh.contains("#moj_import"));
        assertTrue(vsh.contains("#include <minecraft:projection.glsl>"));
    }

    @Test void givenShaders_thenVanillaBehaviourKeptForOtherFills() {
        String vsh = file("assets/minecraft/shaders/core/gui.vsh");
        String fsh = file("assets/minecraft/shaders/core/gui.fsh");
        assertTrue(vsh.contains("gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);"));
        assertTrue(vsh.contains("vertexColor = Color;"));
        // only plain black fills are looked at, and only alpha 1..128 (chat lines up to 127, input field 128)
        assertTrue(vsh.contains("c.r == 0 && c.g == 0 && c.b == 0 && c.a > 0 && c.a <= 128"));
        assertTrue(fsh.contains("fragColor = color * ColorModulator;"));
        assertTrue(fsh.contains("discard;"));
    }

    @Test void givenConversion_whenLineMissing_thenThrows() {
        assertThrows(IllegalStateException.class, () -> ChatLookPack.vertexFor263("#version 330\nvoid main() {}\n"));
        assertThrows(IllegalStateException.class, () -> ChatLookPack.fragmentFor263("#version 330\nvoid main() {}\n"));
    }

    @Test void givenFont_thenBarChipsAndSpaces() {
        String font = file("assets/vystorm_chat/font/chat.json");
        assertTrue(font.contains("vystorm_chat:bar.png"));
        for (int i = 0; i < ChatLookPack.CHIP_PIECES; i++) assertTrue(font.contains("vystorm_chat:chip" + (1 << i) + ".png"));
        assertTrue(font.contains("\"\\uE208\":-256") && font.contains("\"\\uE218\":256"));
        assertTrue(font.contains("\"ascent\":8,\"height\":9"));
    }

    @Test void givenSpaces_thenExactAdvance() {
        for (int px : new int[] { -511, -300, -4, -1, 1, 3, 255, 511 }) assertEquals(px, advance(ChatLookPack.space(px)));
        assertEquals("", ChatLookPack.space(0));
    }

    @Test void givenChipPieces_thenNetAdvanceIsTheWidth() {
        for (int w = 1; w <= 255; w++) assertEquals(w, advance(ChatLookPack.chipPieces(w)), "width " + w);
    }

    @Test void givenBar_thenItsAdvanceInColourWithoutShadow() {
        Component bar = ChatLook.bar(TextColor.color(0x55FFFF));
        TextComponent glyphs = (TextComponent) bar.children().get(0);
        assertEquals(ChatLook.BAR_ADVANCE, advance(glyphs.content()));
        assertEquals(TextColor.color(0x55FFFF), glyphs.color());
        assertEquals(ChatLookPack.FONT, glyphs.font().asString());
        assertNotNull(bar.shadowColor());
        assertEquals(0, bar.shadowColor().alpha(), "no shadow");
    }

    @Test void givenChip_thenBackgroundWidthLabelAndPaddingAddUp() {
        Component label = Component.text("Global", NamedTextColor.WHITE);
        int labelWidth = 6 * 6;
        Component chip = ChatLook.chip(label, labelWidth, ChatLook.Chip.SELECTED);
        TextComponent background = (TextComponent) chip.children().get(0).children().get(0);
        // background: pieces of chipWidth, back, then the left padding
        assertEquals(ChatLook.CHIP_PAD, advance(background.content()));
        assertEquals(label, chip.children().get(1));
        assertEquals(ChatLook.CHIP_PAD, advance(((TextComponent) chip.children().get(2)).content()));
        assertEquals(labelWidth + 2 * ChatLook.CHIP_PAD, ChatLook.chipWidth(labelWidth));
    }

    @Test void givenChipStates_thenTintsAvoidShaderMarkersExceptPulsing() {
        int[] blink = { 0xF7C803, 0xF75004 };
        TextColor unread = ((TextComponent) ChatLook.chip(Component.text("a"), 6, ChatLook.Chip.UNREAD).children().get(0).children().get(0)).color();
        TextColor mention = ((TextComponent) ChatLook.chip(Component.text("a"), 6, ChatLook.Chip.MENTION).children().get(0).children().get(0)).color();
        assertEquals(blink[0], unread.value());
        assertEquals(blink[1], mention.value());
        for (ChatLook.Chip state : new ChatLook.Chip[] { ChatLook.Chip.NORMAL, ChatLook.Chip.SELECTED }) {
            int r = ((TextComponent) ChatLook.chip(Component.text("a"), 6, state).children().get(0).children().get(0)).color().red();
            assertTrue(r > 3 && r != 247, "steady chips must not hit the HUD/dock/blink markers of text.vsh");
        }
    }

    @Test void givenTextShader_thenChipPulseBranchMatchesColours() {
        String text = new String(ScreenShader.packFiles().get("assets/minecraft/shaders/core/text.vsh"), StandardCharsets.UTF_8);
        assertTrue(text.contains("(vystormHud.g == 200 && vystormHud.b == 3) || (vystormHud.g == 80 && vystormHud.b == 4)"));
    }

    @Test void givenRealAssetRegistry_whenRegisteredBesideScreens_thenAccepted() {
        org.bukkit.plugin.Plugin owner = org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class);
        org.mockito.Mockito.when(owner.getName()).thenReturn("VystormChat");
        Vystorm.vystorm_core.pack.AssetRegistry registry = new Vystorm.vystorm_core.pack.AssetRegistry();
        registry.register(owner, ScreenShader.MODULE, ScreenShader.NAMESPACES, ScreenShader.packFiles(), 0);
        assertDoesNotThrow(() -> registry.register(owner, ChatLookPack.MODULE, ChatLookPack.NAMESPACES, ChatLookPack.packFiles(), 0));
        assertTrue(registry.hasModule(ChatLook.MODULE));
    }
}
