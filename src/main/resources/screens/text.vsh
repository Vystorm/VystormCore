#version 330

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:sample_lightmap.glsl>
#endif

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:globals.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
in ivec2 UV2;
#endif

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
uniform sampler2D Sampler2;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;
#endif

out vec4 vertexColor;
out vec2 texCoord0;

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
// Vystorm Screens maps (Vystorm Core 0.59.0): client maps are drawn with this shader too. A map whose row 0 carries the
// Vystorm header is pinned to the screen like a PINNED panel; every other map and all text stay vanilla.
uniform sampler2D Sampler0;

// Header bit: map colour SNOW (255,255,255) = 1, COLOR_BLACK (25,25,25) = 0, anything else = no header.
int vystormBit(int x) {
    ivec3 c = ivec3(round(texelFetch(Sampler0, ivec2(x, 0), 0).rgb * 255.0));
    if (c == ivec3(255, 255, 255)) return 1;
    if (c == ivec3(25, 25, 25)) return 0;
    return -1;
}

// 16-bit word, most significant bit first; -1 when a pixel is no header bit.
int vystormWord(int start) {
    int value = 0;
    for (int i = 0; i < 16; i++) {
        int bit = vystormBit(start + i);
        if (bit < 0) return -1;
        value = value * 2 + bit;
    }
    return value;
}
#endif


// Vystorm HUD window (Vystorm Core 0.59.0): GUI text whose colour has red = 1 belongs to the corner window, which is
// built from boss bar titles. Green = half the row width in GUI pixels (rows are centred on the screen), blue = palette
// index. The shader moves each row to the left edge of a window at the top right and gives it its real colour.
vec4 vystormHudColor(int i) {
    if (i == 0) return vec4(0.949, 0.949, 0.949, 1.0);   // text #F2F2F2
    if (i == 1) return vec4(0.604, 0.639, 0.698, 1.0);   // muted #9AA3B2
    if (i == 2) return vec4(0.890, 0.690, 0.294, 1.0);   // gold #E3B04B
    if (i == 3) return vec4(0.435, 0.812, 0.498, 1.0);   // ok #6FCF7F
    if (i == 4) return vec4(0.878, 0.424, 0.424, 1.0);   // bad #E06C6C
    if (i == 5) return vec4(0.106, 0.122, 0.153, 0.88);  // panel #1B1F27
    if (i == 6) return vec4(0.204, 0.231, 0.278, 1.0);   // empty bar #343B47
    if (i == 7) return vec4(0.227, 0.184, 0.078, 0.92);  // level-up panel #3A2F14
    if (i == 8) return vec4(0.706, 0.361, 1.0, 1.0);     // purple #B45CFF
    return vec4(1.0);
}

// Vystorm HUD dock (Vystorm Core 0.82.0): the whole dock of a player is one boss bar title whose net width is 0, so its
// origin is the screen centre. Red = 2 moves text to the right dock, red = 3 to the left dock (and the target view),
// both 160 px wide and 4 px from the edge. Green = pixels from the top; the glyph's own offset inside its boss bar row
// (rows start at 3 + 19 i) is kept. Blue = palette: 0..8 as above, 16..31 the Minecraft chat colours.
vec4 vystormDockColor(int i) {
    if (i < 16) return vystormHudColor(i);
    int c = i - 16;
    if (c == 0) return vec4(0.0, 0.0, 0.0, 1.0);
    if (c == 1) return vec4(0.0, 0.0, 0.667, 1.0);
    if (c == 2) return vec4(0.0, 0.667, 0.0, 1.0);
    if (c == 3) return vec4(0.0, 0.667, 0.667, 1.0);
    if (c == 4) return vec4(0.667, 0.0, 0.0, 1.0);
    if (c == 5) return vec4(0.667, 0.0, 0.667, 1.0);
    if (c == 6) return vec4(1.0, 0.667, 0.0, 1.0);
    if (c == 7) return vec4(0.667, 0.667, 0.667, 1.0);
    if (c == 8) return vec4(0.333, 0.333, 0.333, 1.0);
    if (c == 9) return vec4(0.333, 0.333, 1.0, 1.0);
    if (c == 10) return vec4(0.333, 1.0, 0.333, 1.0);
    if (c == 11) return vec4(0.333, 1.0, 1.0, 1.0);
    if (c == 12) return vec4(1.0, 0.333, 0.333, 1.0);
    if (c == 13) return vec4(1.0, 0.333, 1.0, 1.0);
    if (c == 14) return vec4(1.0, 1.0, 0.333, 1.0);
    return vec4(1.0);
}

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    vertexColor = Color * sample_lightmap(Sampler2, UV2);
#else
    vertexColor = Color;
#endif
    texCoord0 = UV0;

    // Vystorm Screens pointer (Vystorm Core 0.57.0): glyphs in the marker colour #FEFEFE (near-white,
    // so the pointer still looks like a plain arrow where a shader pack replaces this shader) are mirrored through the view
    // axis, so a world-fixed glyph at the anchor point follows the head like a mouse pointer. Everything else is vanilla.
    // Since 0.59.0 the pointer is also pulled to 0.1 blocks in front of the camera (same place on screen); screens with
    // a map draw it depth-tested there, so the map, which is drawn after all text, cannot cover it.
#ifndef IS_GUI
    if (all(equal(ivec3(round(Color.rgb * 255.0)), ivec3(254, 254, 254)))) {
        // Since 0.66.1 linear in the view angle (ScreenGeometry.pinnedPoint uses the same formula): the pointer sits at
        // (turn, -nod) in radians, the head's yaw and pitch minus those of this glyph vertex, at depth 1. Equal mouse
        // movements move it by equal steps, the same horizontally and vertically, over the whole panel. Before, the view
        // position was mirrored to (-x, -y): a perspective projection that sped up towards the edges (1/cos²).
        vec4 view = ModelViewMat * vec4(Position, 1.0);
        mat3 rot = mat3(ModelViewMat);
        vec3 p = transpose(rot) * view.xyz;                   // this vertex relative to the camera, in the world
        vec3 forward = -vec3(rot[0][2], rot[1][2], rot[2][2]); // camera forward in the world
        vec3 right = vec3(rot[0][0], rot[1][0], rot[2][0]);    // camera right in the world (never tilted)
        float camYaw = atan(-right.z, -right.x);
        float camPitch = asin(clamp(-forward.y, -1.0, 1.0));
        float turn = camYaw - atan(-p.x, p.z);
        turn -= 6.2831853 * floor((turn + 3.1415927) / 6.2831853);
        float nod = camPitch - atan(-p.y, length(p.xz));
        // Hotspot: the arrow tip sat 0.023 left of and 0.016 above the click point (measured in vanilla and Fabric clients,
        // 2026-11-15); move the glyph so the tip is exactly where clicks land.
        vec2 at = vec2(turn, -nod) + vec2(0.023, -0.0164);
        // pulled to 0.1 blocks in front of the camera (same place on the screen)
        gl_Position = ProjMat * vec4(at * 0.1, -0.1, 1.0);
        vertexColor = vec4(1.0);
    }
#endif
    // Vystorm Screens shader-pack pointer (Vystorm Core 0.88.4): the server moves a second pointer glyph in #FEFEFD for
    // clients whose shader pack replaces this shader (there the #FEFEFE glyph is drawn nearly transparent and is hidden).
    // With this shader it is not drawn at all: all its corners go to one point outside the view. World text only (a
    // perspective projection; GUI text is drawn with an orthographic one), checked at run time in every version.
    if (ProjMat[2][3] != 0.0 && all(equal(ivec3(round(Color.rgb * 255.0)), ivec3(254, 254, 253)))) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    }

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
    // Vystorm Screens map tile (Vystorm Core 0.59.0): header words 1..4 are the tile centre and half size in panel
    // units (view space at distance 1), so the tile lands exactly on its panel widget. It is placed 0.12 blocks in
    // front of the camera, before all world geometry and behind the pointer. Row 0 (the header) is never shown.
    if (textureSize(Sampler0, 0) == ivec2(128, 128) && vystormWord(0) == 46499) {
        int cx = vystormWord(16), cy = vystormWord(32), hw = vystormWord(48), hh = vystormWord(64);
        if (cx >= 0 && cy >= 0 && hw >= 0 && hh >= 0) {
            vec2 centre = vec2(float(cx), float(cy)) / 4096.0 - 8.0;
            vec2 extent = vec2(float(hw), float(hh)) / 4096.0;
            vec2 corner = vec2(UV0.x * 2.0 - 1.0, 1.0 - UV0.y * 2.0);
            float depth = 0.12;
            gl_Position = ProjMat * vec4((centre + corner * extent) * depth, -depth, 1.0);
            texCoord0 = vec2(UV0.x, (1.0 + UV0.y * 127.0) / 128.0);
            vertexColor = vec4(1.0);
            sphericalVertexDistance = 0.0;
            cylindricalVertexDistance = 0.0;
        }
    }
#endif
#ifdef IS_GUI
    ivec3 vystormHud = ivec3(round(Color.rgb * 255.0));
    if (vystormHud.r == 1 && Color.a > 0.0) {
        float pixel = ProjMat[0][0];                     // clip units per GUI pixel
        float left = 1.0 - (4.0 + 176.0) * pixel;        // window: 176 px wide, 4 px from the right edge
        gl_Position.x += left + float(vystormHud.g) * pixel;
        gl_Position.y += 4.0 * ProjMat[1][1];            // 4 px below the top edge (GUI y grows downwards)
        vertexColor = vystormHudColor(vystormHud.b);
    }
    if ((vystormHud.r == 2 || vystormHud.r == 3) && Color.a > 0.0) {
        vec2 scale = vec2(ProjMat[0][0], ProjMat[1][1]);  // clip units per GUI pixel (y negative: GUI y grows down)
        vec2 shift = vec2(ProjMat[3][0], ProjMat[3][1]);
        vec2 gui = (gl_Position.xy / gl_Position.w - shift) / scale;
        float guiWidth = ceil(abs(2.0 / scale.x) - 0.01);
        float localX = gui.x - floor(guiWidth * 0.5);
        float localY = mod(gui.y - 3.0 + 4.0, 19.0) - 4.0;
        float left = vystormHud.r == 2 ? abs(2.0 / scale.x) - 4.0 - 160.0 : 4.0;
        vec2 target = vec2(left + localX, 4.0 + float(vystormHud.g) + localY);
        gl_Position.xy = (target * scale + shift) * gl_Position.w;
        vertexColor = vystormDockColor(vystormHud.b);
    }
    // Vystorm chat blink (Vystorm Chat 1.25.0 chat tabs): GUI text in the marker colours #F7C801 (unread) and #F75002
    // (mention or private message) alternates with a second colour, every 10 ticks (unread) or 5 ticks (mention). The
    // markers are exact, so other text is never touched; without this pack they simply stay gold / orange. The text
    // shadow (colour / 4) never matches a marker, so it stays a steady dark shade.
    if (vystormHud.r == 247 && ((vystormHud.g == 200 && vystormHud.b == 1) || (vystormHud.g == 80 && vystormHud.b == 2)) && Color.a > 0.0) {
        bool mention = vystormHud.b == 2;
        float ticks = GameTime * 24000.0;
        float phase = mod(floor(ticks / (mention ? 5.0 : 10.0)), 2.0);
        vec3 first = mention ? vec3(1.0, 0.333, 0.20) : vec3(1.0, 0.784, 0.004);
        vec3 second = mention ? vec3(1.0, 1.0, 0.333) : vec3(1.0, 1.0, 1.0);
        vertexColor = vec4(phase < 0.5 ? first : second, Color.a);
    }
    // Vystorm chat look (Vystorm Core 0.83.0): tab chip backgrounds of the chat tab line in #F7C803 (unread) and
    // #F75004 (mention or private message) pulse between two dark panel tints at the same pace as the labels.
    if (vystormHud.r == 247 && ((vystormHud.g == 200 && vystormHud.b == 3) || (vystormHud.g == 80 && vystormHud.b == 4)) && Color.a > 0.0) {
        bool mention = vystormHud.b == 4;
        float ticks = GameTime * 24000.0;
        float phase = mod(floor(ticks / (mention ? 5.0 : 10.0)), 2.0);
        vec3 first = mention ? vec3(0.333, 0.110, 0.086) : vec3(0.208, 0.235, 0.290);   // #551C16 / #353C4A (the normal chip)
        vec3 second = mention ? vec3(0.588, 0.188, 0.114) : vec3(0.478, 0.369, 0.118);  // #96301D / #7A5E1E
        vertexColor = vec4(phase < 0.5 ? first : second, Color.a);
    }
#endif
}
