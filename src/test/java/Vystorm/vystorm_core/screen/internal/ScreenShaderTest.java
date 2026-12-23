package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScreenShaderTest {
    private final Map<String, byte[]> files = ScreenShader.packFiles();

    private String shader() { return new String(files.get("assets/minecraft/shaders/core/text.vsh"), StandardCharsets.UTF_8); }

    @Test void givenPackFiles_thenShaderFontAndTextureExist() {
        assertTrue(files.containsKey("assets/minecraft/shaders/core/text.vsh"));
        assertTrue(files.containsKey("assets/vystorm_screens/font/screen.json"));
        byte[] png = files.get("assets/vystorm_screens/textures/pointer.png");
        assertNotNull(png);
        assertEquals((byte) 0x89, png[0]);
        assertEquals('P', png[1]);
    }

    @Test void givenShader_thenContainsMarkerOfJavaConstant() {
        int r = ScreenShader.MARKER_RGB >> 16 & 0xFF, g = ScreenShader.MARKER_RGB >> 8 & 0xFF, b = ScreenShader.MARKER_RGB & 0xFF;
        assertTrue(shader().contains("ivec3(" + r + ", " + g + ", " + b + ")"), "shader marker must match MARKER_RGB");
    }

    @Test void givenShader_thenOriginalProjectionLineKeptForOtherText() {
        assertTrue(shader().contains("gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);"));
        assertTrue(shader().startsWith("#version 330"));
    }

    @Test void givenFontJson_thenMapsPointerChar() {
        String font = new String(files.get("assets/vystorm_screens/font/screen.json"), StandardCharsets.UTF_8);
        assertTrue(font.contains("vystorm_screens:pointer.png"));
        assertTrue(font.contains("\uE000") || font.contains("\\uE000"), "pointer char");
        assertTrue(font.contains("vystorm_screens:solid.png"), "solid block glyph");
        assertTrue(files.containsKey("assets/vystorm_screens/textures/solid.png"));
        assertEquals("\uE000", ScreenShader.POINTER);
    }

    @Test void givenRealAssetRegistry_whenRegistered_thenAccepted() {
        org.bukkit.plugin.Plugin core = org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class);
        org.mockito.Mockito.when(core.getName()).thenReturn("vystorm_core");
        Vystorm.vystorm_core.pack.AssetRegistry registry = new Vystorm.vystorm_core.pack.AssetRegistry();
        assertDoesNotThrow(() -> registry.register(core, ScreenShader.MODULE, ScreenShader.NAMESPACES, ScreenShader.packFiles(), 0));
        assertTrue(registry.hasModule(ScreenShader.MODULE));
    }

    private String shader263() { return new String(files.get(ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/text.vsh"), StandardCharsets.UTF_8); }

    /** Declarations of the vanilla 26.3 core/text.vsh (client 26.3, resource format 97.1); its text.fsh reads these locations. */
    private static final String[] VANILLA_263 = {
            "#version 330\n#extension GL_ARB_separate_shader_objects : require\n",
            "#include <minecraft:fog.glsl>", "#include <minecraft:sample_lightmap.glsl>",
            "#include <minecraft:dynamictransforms.glsl>", "#include <minecraft:projection.glsl>",
            "layout(location = 0) in vec3 Position;", "layout(location = 1) in vec4 Color;", "layout(location = 2) in vec2 UV0;",
            "layout(location = 3) in ivec2 UV2;",
            "layout(location = 0) out float sphericalVertexDistance;", "layout(location = 1) out float cylindricalVertexDistance;",
            "layout(location = 2) out vec4 vertexColor;", "layout(location = 3) out vec2 texCoord0;",
    };

    @Test void given26_3Overlay_thenShaderUsesTheVanilla26_3Declarations() {
        String s = shader263();
        assertTrue(s.startsWith(VANILLA_263[0]), "version and extension line first");
        for (String line : VANILLA_263) assertTrue(s.contains(line), "missing: " + line);
        assertFalse(s.contains("#moj_import"), "26.3 rejects #moj_import (invalid directive) and the whole pack fails");
        assertFalse(s.matches("(?s).*\n(in|out) .*"), "every vertex input and output has a location");
    }

    @Test void given26_3Overlay_thenCoreBranchesAreTheSameAsIn26_2() {
        String base = shader(), s = shader263();
        for (String part : new String[] { "ivec3(254, 254, 254)", "vystormWord(0) == 46499", "vystormHudColor(vystormHud.b)",
                "gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);" }) {
            assertTrue(base.contains(part), part);
            assertTrue(s.contains(part), part);
        }
        assertEquals(base.substring(base.indexOf("void main()")).replace("\r\n", "\n"), s.substring(s.indexOf("void main()")));
    }

    private String shader264() { return new String(files.get(ScreenShader.OVERLAY_26_4 + "/assets/minecraft/shaders/core/text.vsh"), StandardCharsets.UTF_8); }

    /**
     * Declarations of the vanilla 26.4 core/text.vsh (client 26.4, resource format 104): fog, lightmap, UV2 and the two
     * distances only under AFFECTED_BY_FOG_AND_LIGHT, the only define 26.4 sets for text besides IS_GRAYSCALE. GUI and
     * see-through text pipelines bind no Fog: a shader that still reads Fog there fails to compile and the pack fails.
     */
    private static final String[] VANILLA_264 = {
            "#version 330\n#extension GL_ARB_separate_shader_objects : require\n",
            "#ifdef AFFECTED_BY_FOG_AND_LIGHT\n#include <minecraft:fog.glsl>\n#include <minecraft:sample_lightmap.glsl>\n#endif",
            "#include <minecraft:dynamictransforms.glsl>", "#include <minecraft:projection.glsl>",
            "layout(location = 0) in vec3 Position;", "layout(location = 1) in vec4 Color;", "layout(location = 2) in vec2 UV0;",
            "#ifdef AFFECTED_BY_FOG_AND_LIGHT\nlayout(location = 3) in ivec2 UV2;\n#endif",
            "layout(location = 0) out float sphericalVertexDistance;", "layout(location = 1) out float cylindricalVertexDistance;",
            "layout(location = 2) out vec4 vertexColor;", "layout(location = 3) out vec2 texCoord0;",
    };

    @Test void given26_4Overlay_thenShaderUsesTheVanilla26_4DefinesAndNoRemovedOnes() {
        String s = shader264();
        assertTrue(s.startsWith(VANILLA_264[0]), "version and extension line first");
        for (String line : VANILLA_264) assertTrue(s.contains(line), "missing: " + line);
        assertFalse(s.contains("IS_GUI") || s.contains("IS_SEE_THROUGH"), "26.4 defines neither");
        assertFalse(s.contains("#moj_import"));
        // Fog and the lightmap are only used where 26.4 binds them
        int guard = s.indexOf("#ifdef AFFECTED_BY_FOG_AND_LIGHT\n    sphericalVertexDistance = fog_spherical_distance(Position);");
        assertTrue(guard > 0, "fog distances only for world text");
        assertTrue(s.contains("vystormWord(0) == 46499") && s.indexOf("vystormWord(0) == 46499") > s.lastIndexOf("#ifdef AFFECTED_BY_FOG_AND_LIGHT"),
                "map tiles stay world text only");
    }

    @Test void given26_4Overlay_thenGuiOnlyPartsUseTheRuntimeGuiCheck() {
        String s = shader264();
        assertTrue(s.contains("bool vystormGuiText() { return ProjMat[2][3] == 0.0 && ProjMat[3][3] == 1.0; }"));
        assertTrue(s.contains("if (!vystormGuiText() && all(equal(ivec3(round(Color.rgb * 255.0)), ivec3(254, 254, 254))))"), "pointer: world text");
        assertTrue(s.contains("ivec3 vystormHud = vystormGuiText() ? ivec3(round(Color.rgb * 255.0)) : ivec3(-1);"), "HUD, dock, chat blink: GUI text");
        for (String part : new String[] { "vystormHudColor(vystormHud.b)", "vystormDockColor(vystormHud.b)", "GameTime * 24000.0" })
            assertTrue(s.contains(part), part);
        // #if / #endif stay balanced after removing the GUI blocks
        long opens = s.lines().filter(l -> l.startsWith("#if")).count(), ends = s.lines().filter(l -> l.startsWith("#endif")).count();
        assertEquals(opens, ends);
    }

    @Test void givenShaderWithoutAConverted264Line_thenConversionFailsLoudly() {
        assertThrows(IllegalStateException.class, () -> ScreenShader.textFor264("#version 330\nvoid main() {}\n"));
    }

    @Test void given26_2Base_thenUnchanged() {
        assertTrue(shader().contains("#moj_import <minecraft:fog.glsl>"));
        assertFalse(shader().contains("layout(location"));
    }

    @Test void givenShaderWithoutAConvertedLine_thenConversionFailsLoudly() {
        assertThrows(IllegalStateException.class, () -> ScreenShader.textFor263("#version 330\nvoid main() {}\n"));
    }

    // ------------------------------------------------------------------ HTML screens fragment shader (0.90.0)

    private static final String FSH_26_2 = "vystorm_26_2/assets/minecraft/shaders/core/text.fsh";

    private String fragment() { return new String(files.get(FSH_26_2), StandardCharsets.UTF_8); }

    @Test void htmlFragmentShaderOnlyFor26_2() {
        assertTrue(files.containsKey(FSH_26_2));
        assertFalse(files.containsKey("assets/minecraft/shaders/core/text.fsh"), "no base fsh: 26.3/26.4 keep their own");
        assertFalse(files.containsKey("vystorm_26_3/assets/minecraft/shaders/core/text.fsh"));
        assertFalse(files.containsKey("vystorm_26_4/assets/minecraft/shaders/core/text.fsh"));
        assertTrue(Vystorm.vystorm_core.pack.PackOverlaysAccess.has("vystorm_26_2", 88, 96), "overlay range 26.2 only");
    }

    @Test void injectedTableMatchesSortedMapColors() {
        String shader = fragment();
        int start = shader.indexOf("int[244](") + 9, end = shader.indexOf(")", start);
        String[] values = shader.substring(start, end).split(",");
        assertEquals(244, values.length);
        for (int i = 0; i < 244; i++)
            assertEquals(Vystorm.vystorm_core.screen.html.internal.TileFormats.sortedRgb(i), Integer.parseInt(values[i].trim()), "entry " + i);
    }

    @Test void signaturesAndRowsMatchJava() {
        String shader = fragment();
        assertTrue(shader.contains(String.format("0x%04X", ScreenMapCodec.SIGNATURE)));
        assertTrue(shader.contains(String.format("0x%04X", Vystorm.vystorm_core.screen.html.internal.TileFormats.SIG_PALETTE)));
        assertTrue(shader.contains(String.format("0x%04X", Vystorm.vystorm_core.screen.html.internal.TileFormats.SIG_TRUECOLOR)));
        assertTrue(shader.contains("9 + (row * 119) / 127"), "palette image rows");
        assertTrue(shader.contains("2 + (row * 126) / 127"), "truecolor image rows");
    }

    @Test void vanillaPathEqualsVanilla26_2() throws Exception {
        String vanilla;
        try (var in = getClass().getResourceAsStream("/vanilla-shaders/26.2/text.fsh")) { vanilla = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        String shader = fragment();
        // remove Core's additions: the comment and helper block, and the three decode lines in main
        int from = shader.indexOf("\n// Vystorm Screens HTML tiles"), to = shader.indexOf("\nvoid main() {");
        assertTrue(from > 0 && to > from, "Core block before main");
        String stripped = (shader.substring(0, from) + shader.substring(to))
                .replace("    vec4 vystorm = vyDecode();\n    if (vystorm.a > 0.0) texColor = vystorm;\n", "");
        assertEquals(vanilla.strip(), stripped.strip());
    }
}
