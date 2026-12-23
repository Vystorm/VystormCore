package Vystorm.vystorm_core.screen.html.internal;

import java.util.Locale;

/**
 * Config {@code screens.html.colour-mode}: how the pack shader turns map colours into the page's true colours.
 * Players whose client cannot draw the canvas always get plain map colours.
 */
public enum HtmlColourMode {
    /** Own table of 244 true colours per tile (8 rows of the tile carry it), full resolution. Default. */
    PALETTE,
    /** Two map pixels make one true-colour pixel (RGB555), half the width per tile. */
    TRUECOLOR,
    /** No conversion: nearest of the 244 map colours with dithering. */
    MAP;

    /** The mode for a config value; unknown or blank values give {@link #PALETTE} (check {@link #known} to warn). */
    public static HtmlColourMode parse(String raw) {
        if (raw == null) return PALETTE;
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PALETTE;
        }
    }

    public static boolean known(String raw) {
        if (raw == null) return false;
        for (HtmlColourMode mode : values()) if (mode.name().equalsIgnoreCase(raw.trim())) return true;
        return false;
    }

    /** The encoder for a player: {@code canvasDrawn} = the client draws Core's map canvas with the pack shader. */
    public TileEncoder encoderFor(boolean canvasDrawn) { return encoderFor(canvasDrawn, -1); }

    /** Resource formats of the clients that get Core's HTML fragment shader (26.2, overlay {@code vystorm_26_2}). */
    static final int SHADER_MIN_FORMAT = 88, SHADER_MAX_FORMAT = 96;

    /**
     * The encoder for a player whose client has resource format {@code clientFormat} (-1 = unknown: the server's own
     * version decides). True colours only where the client gets the decoding shader; everyone else plain map colours.
     */
    public TileEncoder encoderFor(boolean canvasDrawn, int clientFormat) {
        if (!canvasDrawn || this == MAP) return new MapModeEncoder();
        int format = clientFormat > 0 ? clientFormat : serverFormat();
        if (format > 0 && (format < SHADER_MIN_FORMAT || format > SHADER_MAX_FORMAT)) return new MapModeEncoder();
        return this == PALETTE ? new PaletteEncoder() : new TrueColorEncoder();
    }

    private static int serverFormat() {
        try {
            return Vystorm.vystorm_core.pack.ResourcePacks.serverFormat();
        } catch (RuntimeException | LinkageError unknown) {
            return -1;
        }
    }
}
