package Vystorm.vystorm_core.screen;

import net.kyori.adventure.text.format.TextColor;

/**
 * Colours of HUD dock text and bars (since 0.82.0). The dock is drawn by the Core shader, which knows a fixed palette:
 * the HUD window colours and the sixteen Minecraft chat colours. Any other colour is mapped to the nearest entry with
 * {@link #nearest(int)}.
 */
public enum DockColor {
    TEXT(0, 0xF2F2F2), MUTED(1, 0x9AA3B2), GOLD(2, 0xE3B04B), GREEN(3, 0x6FCF7F), RED(4, 0xE06C6C), PURPLE(8, 0xB45CFF),
    BLACK(16, 0x000000), DARK_BLUE(17, 0x0000AA), DARK_GREEN(18, 0x00AA00), DARK_AQUA(19, 0x00AAAA), DARK_RED(20, 0xAA0000),
    DARK_PURPLE(21, 0xAA00AA), ORANGE(22, 0xFFAA00), GRAY(23, 0xAAAAAA), DARK_GRAY(24, 0x555555), BLUE(25, 0x5555FF),
    LIME(26, 0x55FF55), AQUA(27, 0x55FFFF), LIGHT_RED(28, 0xFF5555), PINK(29, 0xFF55FF), YELLOW(30, 0xFFFF55), WHITE(31, 0xFFFFFF);

    private final int palette, rgb;

    DockColor(int palette, int rgb) { this.palette = palette; this.rgb = rgb; }

    /** Index in the shader palette ({@code vystormDockColor} in {@code text.vsh}). */
    public int palette() { return palette; }

    /** The colour the shader draws. */
    public int rgb() { return rgb; }

    /** The palette entry closest to {@code rgb} (squared distance, chat colours before HUD colours on a tie). */
    public static DockColor nearest(int rgb) {
        DockColor best = TEXT;
        long bestDistance = Long.MAX_VALUE;
        for (int pass = 0; pass < 2; pass++) {
            for (DockColor colour : values()) {
                if ((colour.palette >= 16) != (pass == 0)) continue;
                long distance = distance(rgb, colour.rgb);
                if (distance < bestDistance) { bestDistance = distance; best = colour; }
            }
        }
        return best;
    }

    /** {@link #nearest(int)} of an Adventure colour; {@code fallback} when it is null. */
    public static DockColor of(TextColor colour, DockColor fallback) {
        return colour == null ? fallback : nearest(colour.value());
    }

    private static long distance(int a, int b) {
        long dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF), dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF), db = (a & 0xFF) - (b & 0xFF);
        return dr * dr + dg * dg + db * db;
    }
}
