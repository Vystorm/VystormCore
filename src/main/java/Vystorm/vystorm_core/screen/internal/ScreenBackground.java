package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs;
import Vystorm.vystorm_core.screen.ScreenSpec;
import java.util.Locale;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * What a player sees behind a PINNED screen (owner decisions 2026-12-15). Screens that ask for the standard
 * {@link ScreenSpec.Backdrop#BLACK} get the player's choice from the Display settings: dark (the default: a 5x5x5 black
 * concrete room with black maps, sent by packets only) or see-through (the world stays visible behind a dark,
 * semi-transparent backdrop). Other backdrops (DIM, GRAY, WHITE, NONE) stay as the screen asks.
 */
final class ScreenBackground {
    /** Player preferences: the style ({@code see-through} or {@code dark}; absent = server default) and the darkness level. */
    static final String STYLE = "screen.background", LEVEL = "screen.background-level";
    /** Opacity of the see-through backdrop for the darkness levels light, medium, strong. */
    static final int[] LEVELS = { 150, 185, 215 };
    static final int DEFAULT_LEVEL = 1;
    /**
     * Factor for the PINNED distance of half-transparent backdrops: screen and backdrop are drawn this much nearer (and
     * smaller, so they look the same). The depth-tested backdrop then lies about 0.17 blocks in front of the eye (0.3 at
     * the corners of a 16:9 view), nearer than any block the player can stand next to, so nothing pokes through it.
     */
    static final double SEE_THROUGH_NEAR = 0.15;
    /** Colour of the see-through backdrop (the old DIM). */
    static final int TINT = ScreenSpec.Backdrop.DIM.rgb();

    enum Style {
        SEE_THROUGH, DARK;

        /** {@code see-through} (also {@code transparent}, {@code dim}) is the see-through look; anything else the dark room. */
        static Style parse(String text) {
            if (text == null) return DARK;
            return switch (text.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(" ", "-")) {
                case "see-through", "seethrough", "transparent", "dim" -> SEE_THROUGH;
                default -> DARK;
            };
        }

        String key() { return this == DARK ? "dark" : "see-through"; }
    }

    /** The backdrop to draw: colour, opacity (0 = none) and whether the dark room replaces it. */
    record Look(int rgb, int opacity, boolean room) {
        boolean opaque() { return opacity >= 255; }
    }

    private ScreenBackground() { }

    static Look of(ScreenSpec.Backdrop asked, Style style, int level) {
        if (asked != ScreenSpec.Backdrop.BLACK) return new Look(asked.rgb(), asked.opacity(), false);
        if (style == Style.DARK) return new Look(asked.rgb(), asked.opacity(), true);
        return new Look(TINT, LEVELS[clampLevel(level)], false);
    }

    static int clampLevel(int level) { return Math.max(0, Math.min(LEVELS.length - 1, level)); }

    /** The player's own style, or {@code serverDefault} when he has not chosen one. */
    static Style style(Plugin core, Player player, Style serverDefault) {
        try {
            String own = PlayerPrefs.text(core, player, STYLE, null);
            return own == null ? serverDefault : Style.parse(own);
        } catch (RuntimeException | LinkageError noPrefs) { return serverDefault; }
    }

    static int level(Plugin core, Player player) {
        try { return clampLevel((int) Math.round(PlayerPrefs.number(core, player, LEVEL, DEFAULT_LEVEL))); }
        catch (RuntimeException | LinkageError noPrefs) { return DEFAULT_LEVEL; }
    }

    static void saveStyle(Plugin core, Player player, Style style) { PlayerPrefs.setText(core, player, STYLE, style.key()); }

    static void saveLevel(Plugin core, Player player, int level) { PlayerPrefs.setNumber(core, player, LEVEL, clampLevel(level)); }
}
