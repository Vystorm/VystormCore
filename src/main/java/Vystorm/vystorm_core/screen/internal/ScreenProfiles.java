package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs;
import Vystorm.vystorm_core.screen.ScreenProfile;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Stores each player's {@link ScreenProfile} in Core's player preferences ({@code screen.aspect|fov|scale}, since 0.57.0). */
public final class ScreenProfiles {
    static final String ASPECT = "screen.aspect", FOV = "screen.fov", SCALE = "screen.scale";

    private ScreenProfiles() { }

    private static Plugin core() { return JavaPlugin.getProvidingPlugin(ScreenProfiles.class); }

    public static ScreenProfile load(Player player) {
        Plugin core = core();
        ScreenProfile d = ScreenProfile.DEFAULT;
        return new ScreenProfile(PlayerPrefs.number(core, player, ASPECT, d.aspect()),
                (int) Math.round(PlayerPrefs.number(core, player, FOV, d.fov())),
                PlayerPrefs.number(core, player, SCALE, d.scale()));
    }

    /**
     * 0.88.4: the profile layouts are sized for: the player's aspect ratio and size at the 70 degrees field of view of
     * {@link ScreenProfile#DEFAULT}. The runtime scales PINNED screens to the real field of view (ScreenGeometry.viewFit).
     */
    public static ScreenProfile layout(Player player) {
        return load(player).withFov(ScreenProfile.DEFAULT.fov());
    }

    /** 0.88.4: {@link #terminalPixelStep} at the layout field of view (70): the pixel step layouts measure text with. */
    public static double layoutPixelStep(Plugin core, Player player, boolean hudHidden) {
        return ScreenProfile.DEFAULT.screenViewHeight(hudHidden) / pixelHeight(core, player) / ScreenRuntime.PIXEL;
    }

    private static double pixelHeight(Plugin core, Player player) {
        double height = 504;
        if (player.getPersistentDataContainer() != null) {
            double stored = PlayerPrefs.number(core, player, "screen.pixel-height", height);
            if (Double.isFinite(stored) && stored >= 100) height = stored;
        }
        return height;
    }

    // Older profiles only store an aspect ratio. Use the small-window reference until a resolution is supplied.
    public static double terminalPixelStep(Plugin core, Player player, boolean hudHidden) {
        ScreenProfile profile = ScreenProfile.DEFAULT;
        double height = 504;
        if (player.getPersistentDataContainer() != null) {
            double fov = PlayerPrefs.number(core, player, FOV, profile.fov());
            profile = profile.withFov((int) Math.round(fov));
            double stored = PlayerPrefs.number(core, player, "screen.pixel-height", height);
            if (Double.isFinite(stored) && stored >= 100) height = stored;
        }
        return profile.screenViewHeight(hudHidden) / height / ScreenRuntime.PIXEL;
    }

    static void rememberResolution(Player player, String resolution) {
        if (resolution == null) return;
        String[] parts = resolution.trim().split("\\s*[xX×*:]\\s*|\\s+");
        if (parts.length < 2) return;
        double height;
        try { height = Double.parseDouble(parts[1]); } catch (NumberFormatException notANumber) { return; }
        // The settings also accept aspect ratios such as 16:9.
        if (Double.isFinite(height) && height >= 100) PlayerPrefs.setNumber(core(), player, "screen.pixel-height", height);
    }

    public static void save(Player player, ScreenProfile profile) {
        Plugin core = core();
        PlayerPrefs.setNumber(core, player, ASPECT, profile.aspect());
        PlayerPrefs.setNumber(core, player, FOV, profile.fov());
        PlayerPrefs.setNumber(core, player, SCALE, profile.scale());
    }
}
