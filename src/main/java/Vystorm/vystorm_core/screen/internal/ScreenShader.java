package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.pack.ResourcePacks;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.plugin.Plugin;

/**
 * Pack module {@code vystorm_screens} of Vystorm Screens (since 0.57.0): the 26.2 {@code text.vsh} with one extra branch
 * that mirrors glyphs in {@link #MARKER_RGB} through the view axis (the PINNED mouse pointer), plus the pointer glyph
 * {@link #POINTER} in font {@link #FONT}. The texture is stored rotated by 180° because the mirror turns it back.
 * Since 0.59.0 a second branch pins client maps that carry the {@link ScreenMapCodec} header onto the screen
 * (map widgets of PINNED screens); the pointer is pulled close to the camera so a depth-tested pointer stays above them.
 */
public final class ScreenShader {
    /** Text colour that marks the pointer glyph; the shader compares exactly against (254, 1, 254). */
    public static final int MARKER_RGB = 0xFEFEFE;
    public static final String POINTER = "\uE000";
    /**
     * 0.88.4: text colour of the second pointer glyph that the server moves for shader packs; Core's shader never draws
     * it, a shader pack that replaces Core's shader draws it where clicks land.
     */
    public static final int PACK_POINTER_RGB = 0xFEFEFD;
    /** 0.88.4: text opacity of the shader pointer: below the vanilla alpha cut, so a shader pack hides it; Core's shader draws it opaque. */
    public static final byte POINTER_OPACITY = 16;
    /** A solid 8x8 px block (white, tinted by the text colour), stretched for panel backgrounds and the backdrop. */
    public static final String SOLID = "\uE001";
    public static final String FONT = "vystorm_screens:screen";
    public static final String MODULE = "vystorm_screens";
    /** Own namespace only; the {@code assets/minecraft/} shader override is allowed for every module. */
    public static final List<String> NAMESPACES = List.of(MODULE);

    private ScreenShader() { }

    /**
     * Pack overlay for 26.3 clients and newer (resource format 97 and up, see {@code PackBuilder.OVERLAYS}). 26.3
     * compiles core shaders with a new compiler: {@code #moj_import} is an invalid directive there and vertex inputs
     * and outputs need explicit locations, so the 26.2 shader made the whole pack fail (FAILED_RELOAD).
     */
    public static final String OVERLAY_26_3 = "vystorm_26_3";

    /**
     * Pack overlay for 26.4 clients and newer (resource format 104 and up, 0.84.0). 26.4 builds its text pipelines from
     * variants: world text gets the define AFFECTED_BY_FOG_AND_LIGHT (and only then the Fog and lightmap bindings), GUI
     * and see-through text get no define at all (IS_GUI and IS_SEE_THROUGH are gone). The 26.3 shader made every GUI
     * text pipeline fail ("Unable to find shader defined uniform (Fog)"), so the whole pack failed (FAILED_RELOAD).
     */
    public static final String OVERLAY_26_4 = "vystorm_26_4";

    /** Overlay of 26.2 clients (resource formats 88 to 96): the HTML-screen fragment shader. @since 0.90.0 */
    public static final String OVERLAY_26_2 = "vystorm_26_2";

    /** Core's text.fsh with the 244 sorted map colours of {@code TileFormats} written into its constant table. */
    static String htmlFragment() {
        String shader = new String(resource("screens/text.fsh"), StandardCharsets.UTF_8);
        StringBuilder table = new StringBuilder();
        for (int i = 0; i < Vystorm.vystorm_core.screen.html.internal.TileFormats.TABLE_SIZE; i++) {
            if (i > 0) table.append(", ");
            table.append(Vystorm.vystorm_core.screen.html.internal.TileFormats.sortedRgb(i));
        }
        if (!shader.contains("/*VYSTORM_SORTED_RGB*/")) throw new IllegalStateException("text.fsh without colour table marker");
        return shader.replace("/*VYSTORM_SORTED_RGB*/", table);
    }

    public static Map<String, byte[]> packFiles() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String text = new String(resource("screens/text.vsh"), StandardCharsets.UTF_8);
        files.put("assets/minecraft/shaders/core/text.vsh", text.getBytes(StandardCharsets.UTF_8));
        files.put(OVERLAY_26_3 + "/assets/minecraft/shaders/core/text.vsh", textFor263(text).getBytes(StandardCharsets.UTF_8));
        files.put(OVERLAY_26_4 + "/assets/minecraft/shaders/core/text.vsh", textFor264(text).getBytes(StandardCharsets.UTF_8));
        // 0.90.0: HTML screens. The fragment shader that turns palette/truecolor tiles into true colours, for 26.2
        // clients only (its own overlay); 26.3 and 26.4 keep their vanilla text.fsh and get plain map colours.
        files.put(OVERLAY_26_2 + "/assets/minecraft/shaders/core/text.fsh", htmlFragment().getBytes(StandardCharsets.UTF_8));
        files.put("assets/vystorm_screens/textures/pointer.png", resource("screens/pointer.png"));
        files.put("assets/vystorm_screens/textures/solid.png", resource("screens/solid.png"));
        String font = "{\"providers\":["
                + "{\"type\":\"bitmap\",\"file\":\"vystorm_screens:pointer.png\",\"ascent\":8,\"height\":16,\"chars\":[\"\\uE000\"]},"
                + "{\"type\":\"bitmap\",\"file\":\"vystorm_screens:solid.png\",\"ascent\":7,\"height\":8,\"chars\":[\"\\uE001\"]}]}";
        files.put("assets/vystorm_screens/font/screen.json", font.getBytes(StandardCharsets.UTF_8));
        // HUD window (0.59.0): panel slices for 2 and 3 rows, a bar segment, and negative/positive spaces.
        files.put("assets/vystorm_screens/textures/hud_panel2.png", png(8, HudGlyphs.PANEL2_HEIGHT));
        files.put("assets/vystorm_screens/textures/hud_panel3.png", png(8, HudGlyphs.PANEL3_HEIGHT));
        files.put("assets/vystorm_screens/textures/hud_bar.png", png(HudGlyphs.SEGMENT_WIDTH, 5));
        files.put("assets/vystorm_screens/font/hud.json", HudGlyphs.fontJson().getBytes(StandardCharsets.UTF_8));
        // HUD dock (0.82.0): row background, gap strip, bar pieces of 1..64 px.
        files.put("assets/vystorm_screens/textures/dock_bg.png", png(8, DockGlyphs.LINE));
        files.put("assets/vystorm_screens/textures/dock_strip.png", band(8, DockGlyphs.LINE, 0, DockGlyphs.STRIP));
        for (int i = 0; i < DockGlyphs.BAR_PIECES; i++) files.put("assets/vystorm_screens/textures/dock_bar" + (1 << i) + ".png", band(1 << i, 7, 2, 4));
        files.put("assets/vystorm_screens/font/dock.json", DockGlyphs.fontJson().getBytes(StandardCharsets.UTF_8));
        // WHITE boss bars draw no bar: the HUD window uses them as rows (their titles only).
        files.put("assets/minecraft/textures/gui/sprites/boss_bar/white_background.png", transparentPng());
        files.put("assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png", transparentPng());
        return files;
    }

    /** Lines of the 26.2 shader and their 26.3 form (taken from the vanilla 26.3 {@code core/text.vsh}). */
    private static final String[][] TO_26_3 = {
            { "#version 330\n", "#version 330\n#extension GL_ARB_separate_shader_objects : require\n" },
            { "\nin vec3 Position;", "\nlayout(location = 0) in vec3 Position;" },
            { "\nin vec4 Color;", "\nlayout(location = 1) in vec4 Color;" },
            { "\nin vec2 UV0;", "\nlayout(location = 2) in vec2 UV0;" },
            { "\nin ivec2 UV2;", "\nlayout(location = 3) in ivec2 UV2;" },
            { "\nout float sphericalVertexDistance;", "\nlayout(location = 0) out float sphericalVertexDistance;" },
            { "\nout float cylindricalVertexDistance;", "\nlayout(location = 1) out float cylindricalVertexDistance;" },
            { "\nout vec4 vertexColor;", "\nlayout(location = 2) out vec4 vertexColor;" },
            { "\nout vec2 texCoord0;", "\nlayout(location = 3) out vec2 texCoord0;" },
    };

    /**
     * The 26.3 form of Core's {@code text.vsh}: the extension line, {@code #include} instead of {@code #moj_import},
     * and the vertex inputs and outputs at the locations vanilla 26.3 uses (its {@code text.fsh} reads them there).
     * Everything Core adds stays the same. Throws when a line is missing, so a changed shader cannot ship half converted.
     */
    static String textFor263(String text) {
        String out = text.replace("\r\n", "\n");
        for (String[] pair : TO_26_3) {
            if (!out.contains(pair[0])) throw new IllegalStateException("text.vsh has no line '" + pair[0].trim() + "' to convert for 26.3");
            out = out.replace(pair[0], pair[1]);
        }
        if (!out.contains("#moj_import")) throw new IllegalStateException("text.vsh has no #moj_import to convert for 26.3");
        return out.replace("#moj_import", "#include");
    }

    /** Compile-time checks of the 26.3 shader and their 26.4 form (vanilla 26.4 {@code core/text.vsh}). */
    private static final String[][] TO_26_4 = {
            // world text (not GUI, not see-through): the only variant with fog, lightmap, UV2 and the map sampler work
            { "#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)", "#ifdef AFFECTED_BY_FOG_AND_LIGHT" },
            // the pointer runs for all world text (also see-through); GUI text is told apart at run time below
            { "#ifndef IS_GUI\n    if (all(equal(ivec3(round(Color.rgb * 255.0)), ivec3(254, 254, 254)))) {",
              "    if (!vystormGuiText() && all(equal(ivec3(round(Color.rgb * 255.0)), ivec3(254, 254, 254)))) {" },
            { "        vertexColor = vec4(1.0);\n    }\n#endif\n", "        vertexColor = vec4(1.0);\n    }\n" },
            // HUD window, dock and chat blink: GUI text only
            { "#ifdef IS_GUI\n    ivec3 vystormHud = ivec3(round(Color.rgb * 255.0));",
              "    ivec3 vystormHud = vystormGuiText() ? ivec3(round(Color.rgb * 255.0)) : ivec3(-1);" },
            { "        vertexColor = vec4(phase < 0.5 ? first : second, Color.a);\n    }\n#endif\n}",
              "        vertexColor = vec4(phase < 0.5 ? first : second, Color.a);\n    }\n}" },
            { "\nvoid main() {", "\n// 26.4 has no define for GUI text: it is drawn with an orthographic projection (no perspective w), world text\n"
              + "// (also see-through name tags and Vystorm screens) with a perspective one.\n"
              + "bool vystormGuiText() { return ProjMat[2][3] == 0.0 && ProjMat[3][3] == 1.0; }\n\nvoid main() {" },
    };

    /**
     * The 26.4 form of Core's {@code text.vsh}: the 26.3 form, with the world-text sections under
     * AFFECTED_BY_FOG_AND_LIGHT and the GUI-only parts behind a run-time projection check. Throws when a line is missing
     * or a removed define is still used, so a changed shader cannot ship half converted.
     */
    static String textFor264(String text) {
        String out = textFor263(text);
        for (String[] pair : TO_26_4) {
            if (!out.contains(pair[0])) throw new IllegalStateException("text.vsh has no '" + pair[0].trim().split("\n")[0] + "' to convert for 26.4");
            out = out.replace(pair[0], pair[1]);
        }
        if (out.contains("IS_GUI") || out.contains("IS_SEE_THROUGH"))
            throw new IllegalStateException("text.vsh still uses IS_GUI or IS_SEE_THROUGH, which 26.4 never defines");
        return out;
    }

    /** A solid white PNG (tinted by the text colour). */
    static byte[] png(int width, int height) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) image.setRGB(x, y, 0xFFFFFFFF);
        return encode(image);
    }

    /** A transparent PNG with {@code rows} white rows from {@code from} (a glyph's ascent may not exceed its height, so thin glyphs carry empty rows). */
    static byte[] band(int width, int height, int from, int rows) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = from; y < Math.min(height, from + rows); y++) for (int x = 0; x < width; x++) image.setRGB(x, y, 0xFFFFFFFF);
        return encode(image);
    }

    static byte[] transparentPng() {
        return encode(new java.awt.image.BufferedImage(182, 5, java.awt.image.BufferedImage.TYPE_INT_ARGB));
    }

    /** 0.88.0: the same bytes on every Java version (ImageIO's zlib differs), so the generic pack keeps its SHA-1. */
    private static byte[] encode(java.awt.image.BufferedImage image) {
        return Vystorm.vystorm_core.pack.internal.StablePng.encode(image);
    }

    public static void register(Plugin core) {
        ResourcePacks.register(core, MODULE, NAMESPACES, packFiles(), 0);
    }

    private static byte[] resource(String path) {
        try (InputStream in = ScreenShader.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing Core resource " + path);
            return in.readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
