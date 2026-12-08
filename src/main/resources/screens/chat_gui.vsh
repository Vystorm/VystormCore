#version 330

// Vystorm chat look (Vystorm Core 0.83.0, pack module vystorm_chat): the vanilla GUI shader plus a check for the two
// fills of the vanilla chat. Everything else drawn with this shader (inventories, menus, boss bars, the scoreboard)
// keeps its vanilla colour: only plain black fills at the chat's exact places are marked.
//  - chat line background: black, alpha 1..127 (ARGB.black(lineAlpha * 0.5), the default text background opacity),
//    left edge at x = 0, right edge 52..332 (chat width 40..320 + 12), top and bottom on the 9 px line grid that ends
//    40 px above the screen bottom (chat scale 100 %, line spacing 0, the defaults).
//  - chat input field (chat open): black, alpha 128, exactly x 2..width-2, y height-14..height-2.
// Each vertex is tested on its own, so a quad is styled only when all four corners pass (the flag must stay 1 across it).

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;

out vec4 vertexColor;
out vec4 vystormChat;
out vec2 vystormGui;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    vertexColor = Color;
    vystormChat = vec4(0.0);
    vystormGui = vec2(0.0);

    ivec4 c = ivec4(round(Color * 255.0));
    if (c.r == 0 && c.g == 0 && c.b == 0 && c.a > 0 && c.a <= 128) {
        vec2 scale = vec2(ProjMat[0][0], ProjMat[1][1]);   // clip units per GUI pixel (y negative: GUI y grows down)
        vec2 shift = vec2(ProjMat[3][0], ProjMat[3][1]);
        vec2 gui = (gl_Position.xy / gl_Position.w - shift) / scale;
        float width = floor(abs(2.0 / scale.x) + 0.5);
        float height = floor(abs(2.0 / scale.y) + 0.5);
        if (c.a == 128) {
            bool x = abs(gui.x - 2.0) < 0.05 || abs(gui.x - (width - 2.0)) < 0.05;
            bool y = abs(gui.y - (height - 14.0)) < 0.05 || abs(gui.y - (height - 2.0)) < 0.05;
            if (x && y) {
                // y = input flag, z = 0 at the left edge and 1 at the right edge; gui = position inside the field
                vystormChat = vec4(0.0, 1.0, gui.x < width * 0.5 ? 0.0 : 1.0, 1.0);
                vystormGui = gui - vec2(2.0, height - 14.0);
            }
        } else {
            float up = (height - 40.0) - gui.y;              // pixels above the chat bottom
            float grid = abs(up - 9.0 * floor(up / 9.0 + 0.5));
            bool left = abs(gui.x) < 0.05;
            bool right = gui.x > 51.95 && gui.x < 332.05;
            if (up > -0.05 && grid < 0.05 && (left || right)) {
                // x = line flag, z = 0 left / 1 right, w = how far the line has faded in (1 = fully shown)
                vystormChat = vec4(1.0, 0.0, left ? 0.0 : 1.0, float(c.a) / 127.0);
                vystormGui = vec2(gui.x, up);
            }
        }
    }
}
