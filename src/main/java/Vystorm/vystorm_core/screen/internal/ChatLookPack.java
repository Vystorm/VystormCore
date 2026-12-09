package Vystorm.vystorm_core.screen.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pack module {@code vystorm_chat} (since 0.83.0): the Vystorm look for the vanilla chat. Registered only when a chat
 * plugin asks for it ({@link Vystorm.vystorm_core.chat.ChatLook#enable}).
 * <ul>
 *   <li>{@code core/gui.vsh} + {@code gui.fsh}: the vanilla GUI shader with one extra test that recognises the chat's
 *       line backgrounds and its input field by colour and exact position and draws them as a Vystorm panel.</li>
 *   <li>Font {@link #FONT}: a channel bar (2 x 9 px, the full line height), tab chip pieces 1..128 px wide and
 *       negative/positive spaces, all tinted by the text colour.</li>
 * </ul>
 * The 26.2 shaders are the base files, the 26.3 forms (explicit locations, {@code #include}) go into the 26.3 overlay.
 */
public final class ChatLookPack {
    public static final String MODULE = "vystorm_chat";
    public static final String FONT = "vystorm_chat:chat";
    public static final List<String> NAMESPACES = List.of(MODULE);
    /** Channel bar, first chip piece (chip i is 2^i px wide), first negative and positive space (2^i px). */
    public static final char BAR = '', CHIP0 = '', SPACE_NEG = '', SPACE_POS = '';
    public static final int CHIP_PIECES = 8, LINE = 9, BAR_WIDTH = 2;

    private ChatLookPack() {}

    public static Map<String, byte[]> packFiles() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String vsh = new String(resource("screens/chat_gui.vsh"), StandardCharsets.UTF_8);
        String fsh = new String(resource("screens/chat_gui.fsh"), StandardCharsets.UTF_8);
        files.put("assets/minecraft/shaders/core/gui.vsh", vsh.getBytes(StandardCharsets.UTF_8));
        files.put("assets/minecraft/shaders/core/gui.fsh", fsh.getBytes(StandardCharsets.UTF_8));
        files.put(ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.vsh", vertexFor263(vsh).getBytes(StandardCharsets.UTF_8));
        files.put(ScreenShader.OVERLAY_26_3 + "/assets/minecraft/shaders/core/gui.fsh", fragmentFor263(fsh).getBytes(StandardCharsets.UTF_8));
        // 26.4 (0.84.0): vanilla gui.vsh/gui.fsh now use #include like the 26.3 form; the overlays do not overlap
        files.put(ScreenShader.OVERLAY_26_4 + "/assets/minecraft/shaders/core/gui.vsh", vertexFor263(vsh).getBytes(StandardCharsets.UTF_8));
        files.put(ScreenShader.OVERLAY_26_4 + "/assets/minecraft/shaders/core/gui.fsh", fragmentFor263(fsh).getBytes(StandardCharsets.UTF_8));
        files.put("assets/vystorm_chat/textures/bar.png", ScreenShader.png(BAR_WIDTH, LINE));
        // chips leave the bottom row of the line free: lines stay apart and the gold bottom line of the box stays visible
        for (int i = 0; i < CHIP_PIECES; i++) files.put("assets/vystorm_chat/textures/chip" + (1 << i) + ".png", ScreenShader.band(1 << i, LINE, 0, LINE - 1));
        files.put("assets/vystorm_chat/font/chat.json", fontJson().getBytes(StandardCharsets.UTF_8));
        return files;
    }

    /** Bar and chips: ascent 8, height 9, so they cover a chat line from 1 px above the text to its bottom. */
    static String fontJson() {
        StringBuilder out = new StringBuilder("{\"providers\":[");
        out.append("{\"type\":\"bitmap\",\"file\":\"vystorm_chat:bar.png\",\"ascent\":8,\"height\":").append(LINE)
                .append(",\"chars\":[\"").append(unicode(BAR)).append("\"]},");
        for (int i = 0; i < CHIP_PIECES; i++)
            out.append("{\"type\":\"bitmap\",\"file\":\"vystorm_chat:chip").append(1 << i).append(".png\",\"ascent\":8,\"height\":").append(LINE)
                    .append(",\"chars\":[\"").append(unicode(CHIP0 + i)).append("\"]},");
        out.append("{\"type\":\"space\",\"advances\":{");
        for (int i = 0; i < 9; i++) out.append(i == 0 ? "" : ",").append("\"").append(unicode(SPACE_NEG + i)).append("\":").append(-(1 << i));
        for (int i = 0; i < 9; i++) out.append(",\"").append(unicode(SPACE_POS + i)).append("\":").append(1 << i);
        return out.append("}}]}").toString();
    }

    /** Space glyphs advancing {@code px} (negative = back), at most 511 px either way. */
    public static String space(int px) {
        if (px == 0) return "";
        StringBuilder out = new StringBuilder();
        int base = px < 0 ? SPACE_NEG : SPACE_POS, left = Math.min(511, Math.abs(px));
        for (int i = 8; i >= 0; i--) if ((left & (1 << i)) != 0) out.append((char) (base + i));
        return out.toString();
    }

    /** Chip pieces for a chip of {@code width} px (1..255), each followed by a 1 px step back (a bitmap glyph advances width + 1); net advance {@code width}. */
    public static String chipPieces(int width) {
        int w = Math.max(1, Math.min(255, width));
        StringBuilder out = new StringBuilder();
        for (int i = CHIP_PIECES - 1; i >= 0; i--) if ((w & (1 << i)) != 0) out.append((char) (CHIP0 + i)).append(space(-1));
        return out.toString();
    }

    private static final String[][] VERTEX_26_3 = {
            { "#version 330\n", "#version 330\n#extension GL_ARB_separate_shader_objects : require\n" },
            { "\nin vec3 Position;", "\nlayout(location = 0) in vec3 Position;" },
            { "\nin vec4 Color;", "\nlayout(location = 1) in vec4 Color;" },
            { "\nout vec4 vertexColor;", "\nlayout(location = 0) out vec4 vertexColor;" },
            { "\nout vec4 vystormChat;", "\nlayout(location = 1) out vec4 vystormChat;" },
            { "\nout vec2 vystormGui;", "\nlayout(location = 2) out vec2 vystormGui;" },
    };
    private static final String[][] FRAGMENT_26_3 = {
            { "#version 330\n", "#version 330\n#extension GL_ARB_separate_shader_objects : require\n" },
            { "\nin vec4 vertexColor;", "\nlayout(location = 0) in vec4 vertexColor;" },
            { "\nin vec4 vystormChat;", "\nlayout(location = 1) in vec4 vystormChat;" },
            { "\nin vec2 vystormGui;", "\nlayout(location = 2) in vec2 vystormGui;" },
            { "\nout vec4 fragColor;", "\nlayout(location = 0) out vec4 fragColor;" },
    };

    static String vertexFor263(String source) { return convert(source, VERTEX_26_3); }

    static String fragmentFor263(String source) { return convert(source, FRAGMENT_26_3); }

    /** The 26.3 form: extension line, explicit locations, {@code #include}. Throws when a line is missing. */
    private static String convert(String source, String[][] pairs) {
        String out = source.replace("\r\n", "\n");
        for (String[] pair : pairs) {
            if (!out.contains(pair[0])) throw new IllegalStateException("chat shader has no line '" + pair[0].trim() + "' to convert for 26.3");
            out = out.replace(pair[0], pair[1]);
        }
        if (!out.contains("#moj_import")) throw new IllegalStateException("chat shader has no #moj_import to convert for 26.3");
        return out.replace("#moj_import", "#include");
    }

    private static String unicode(int c) { return String.format("\\u%04X", c); }

    private static byte[] resource(String path) {
        try (InputStream in = ChatLookPack.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing Core resource " + path);
            return in.readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
