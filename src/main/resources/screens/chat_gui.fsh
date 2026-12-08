#version 330

// Vystorm chat look (Vystorm Core 0.83.0): fills the vertex shader marked as chat line or chat input field get the
// Vystorm panel colours; every other fill keeps the vanilla colour.

#moj_import <minecraft:dynamictransforms.glsl>

in vec4 vertexColor;
in vec4 vystormChat;
in vec2 vystormGui;

out vec4 fragColor;

const vec3 PANEL = vec3(0.106, 0.122, 0.153);     // #1B1F27, the panel of Vystorm screens and the HUD
const vec3 PANEL_HI = vec3(0.157, 0.176, 0.220);  // #282D38, lighter left end of the gradient
const vec3 EDGE = vec3(0.243, 0.275, 0.333);      // #3E4655, frame line
const vec3 GOLD = vec3(0.890, 0.690, 0.294);      // #E3B04B, Vystorm accent

// Width of the quad in GUI pixels: GUI x over the 0..1 edge coordinate, both linear across the quad.
float quadWidth() {
    float du = dFdx(vystormChat.z);
    return abs(du) < 1e-6 ? 1e6 : abs(dFdx(vystormGui.x) / du);
}

void main() {
    vec4 color = vertexColor;
    if (vystormChat.x > 0.999) {
        // chat line: panel with a light-to-dark gradient, a frame line on the left and right, a gold line under the
        // bottom line; faded lines (chat closed) keep their vanilla fade
        float right = (1.0 - vystormChat.z) * quadWidth();
        vec3 rgb = mix(PANEL_HI, PANEL, clamp(vystormChat.z * 1.4, 0.0, 1.0));
        float alpha = 0.86;
        if (right < 1.0 || vystormGui.x < 1.0) { rgb = EDGE; alpha = 0.95; }
        if (vystormGui.y < 1.0) { rgb = GOLD; alpha = 0.95; }
        color = vec4(rgb, alpha * clamp(vystormChat.w, 0.0, 1.0));
    } else if (vystormChat.y > 0.999) {
        // chat input field: panel, frame, gold line at the bottom and a gold mark at the left end
        float w = quadWidth();
        vec2 p = vystormGui;
        vec3 rgb = PANEL;
        float alpha = 0.92;
        if (p.x < 1.0 || p.x > w - 1.0 || p.y < 1.0) { rgb = EDGE; alpha = 1.0; }
        if (p.y > 11.0 || p.x < 1.0 && p.y > 2.0 && p.y < 10.0) { rgb = GOLD; alpha = 1.0; }
        color = vec4(rgb, alpha);
    }
    if (color.a == 0.0) {
        discard;
    }
    fragColor = color * ColorModulator;
}
