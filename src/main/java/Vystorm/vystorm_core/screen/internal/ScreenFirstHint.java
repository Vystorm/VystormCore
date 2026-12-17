package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs;
import Vystorm.vystorm_core.lang.Localization;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * 0.88.2 (owner, T-785): the first time a player opens a screen menu he gets one chat line that says where the menu
 * settings are (Display, with the Shader setting for shader packs) and links to {@code /screen settings}. Shown once
 * per player, ever (player pref {@link #PREF}); {@code screens.first-hint} in Core's config switches it off.
 * <p>
 * {@link ScreenRuntime} calls it before the new screen takes the HUD, so the line is not held with the chat that
 * arrives while a pinned screen is open: it shows at once over the menu, and T plus a click opens Display.
 */
public final class ScreenFirstHint {
    /** Player pref: the tip was shown. */
    public static final String PREF = "screen.first-hint-shown";

    private ScreenFirstHint() { }

    /** Sends the tip when {@code enabled} and not shown to this player before; true when it was sent. */
    public static boolean offer(Plugin core, Player player, boolean enabled) {
        if (!enabled || player == null) return false;
        if (PlayerPrefs.bool(core, player, PREF, false)) return false;
        PlayerPrefs.setBool(core, player, PREF, true);
        Localization.get().core().send(player, "screen.first-hint");
        return true;
    }
}
