#version 330

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#moj_import <minecraft:fog.glsl>
#endif

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
#endif

in vec4 vertexColor;
in vec2 texCoord0;

out vec4 fragColor;

// Vystorm Screens HTML tiles (Vystorm Core 0.90.0). Vanilla 26.2 text.fsh plus one branch: a 128x128 map whose row 0
// carries the Vystorm header and whose row 1 starts with the palette or truecolor signature is decoded into true
// colours (see Core's screen/html/internal/TileFormats, PaletteEncoder, TrueColorEncoder; the Java reference decoder in
// the tests is the specification of this code). Everything else, all text and all other maps, takes the vanilla path.

// The 244 visible map colours as packed RGB, ascending; Core writes the values when it builds the pack.
const int VY_SORTED[244] = int[244](/*VYSTORM_SORTED_RGB*/);

int vyPacked(ivec2 at) {
    ivec3 c = ivec3(round(texelFetch(Sampler0, at, 0).rgb * 255.0));
    return (c.r << 16) | (c.g << 8) | c.b;
}

// Index 0..243 of a map colour (binary search over VY_SORTED), -1 when it is no map colour.
int vyIndex(ivec2 at) {
    int key = vyPacked(at);
    int low = 0, high = 243;
    while (low <= high) {
        int mid = (low + high) >> 1;
        int value = VY_SORTED[mid];
        if (value == key) return mid;
        if (value < key) low = mid + 1; else high = mid - 1;
    }
    return -1;
}

// 16 bits from pixels x0..x0+15 of row y: snow (255,255,255) = 1, black (25,25,25) = 0, anything else = -1.
int vyBits(int x0, int y) {
    int value = 0;
    for (int i = 0; i < 16; i++) {
        int c = vyPacked(ivec2(x0 + i, y));
        if (c == 0xFFFFFF) value = (value << 1) | 1;
        else if (c == 0x191919) value = value << 1;
        else return -1;
    }
    return value;
}

// The true colour of this fragment of a Vystorm HTML tile, or alpha 0 when the texture is no such tile.
vec4 vyDecode() {
    if (textureSize(Sampler0, 0) != ivec2(128, 128)) return vec4(0.0);
    if (vyBits(0, 0) != 0xB5A3) return vec4(0.0);
    int mode = vyBits(0, 1);
    if (mode != 0x5A3C && mode != 0x3CA5) return vec4(0.0);
    int tx = clamp(int(floor(texCoord0.x * 128.0)), 0, 127);
    int row = clamp(int(floor(texCoord0.y * 128.0)), 1, 127) - 1; // 0..126 over the tile
    if (mode == 0x5A3C) {
        // palette: rows 1..8 hold signature and table, rows 9..127 the image, stretched over the whole tile
        int src = 9 + (row * 119) / 127;
        int entry = vyIndex(ivec2(tx, src));
        if (entry < 0) return vec4(0.0);
        int rgb = 0;
        for (int k = 0; k < 4; k++) {
            int p = 16 + entry * 4 + k;
            int part = vyIndex(ivec2(p % 128, 1 + p / 128));
            rgb = (rgb << 6) | max(part, 0);
        }
        return vec4(float((rgb >> 16) & 255) / 255.0, float((rgb >> 8) & 255) / 255.0, float(rgb & 255) / 255.0, 1.0);
    }
    // truecolor: row 1 holds the signature, rows 2..127 the image; two map pixels carry one RGB555 pixel
    int src = 2 + (row * 126) / 127;
    int x0 = tx - (tx & 1);
    int a = vyIndex(ivec2(x0, src)), b = vyIndex(ivec2(x0 + 1, src));
    if (a < 0 || b < 0) return vec4(0.0);
    int v = a * 244 + b;
    vec3 c = vec3(float(((v >> 10) & 31) * 8 + 4), float(((v >> 5) & 31) * 8 + 4), float((v & 31) * 8 + 4));
    return vec4(min(c, vec3(255.0)) / 255.0, 1.0);
}

void main() {
#ifdef IS_GRAYSCALE
    vec4 texColor = texture(Sampler0, texCoord0).rrrr;
#else
    vec4 texColor = texture(Sampler0, texCoord0);
    vec4 vystorm = vyDecode();
    if (vystorm.a > 0.0) texColor = vystorm;
#endif

#ifdef IS_SEE_THROUGH
    vec4 color = texColor * vertexColor;
#else
    vec4 color = texColor * vertexColor * ColorModulator;
#endif
    if (color.a < 0.1) {
        discard;
    }

#ifdef IS_SEE_THROUGH
    fragColor = color * ColorModulator;
#elif defined(IS_GUI)
    fragColor = color;
#else
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
#endif
}
