package Vystorm.vystorm_core.screen.internal;

import java.util.Locale;

/**
 * 0.88.2: the stored value of the player pref {@code screen.pointer} and what it means.
 * <ul>
 *   <li>{@code auto} (default): normal shader pointer, clicks are watched for a pointer that moves the wrong way.</li>
 *   <li>{@code auto-mirror}: auto noticed a shader pack and inverted the controls; clicks are still watched, the other
 *   way round, so the pointer turns back to normal once the shader pack is gone.</li>
 *   <li>{@code shader}: the player's own choice, always the normal pointer; never changed by detection.</li>
 *   <li>{@code inverted}: the player's own choice, always inverted; never changed by detection.</li>
 * </ul>
 * Before 0.88.2 the detection stored {@code mirror} (0.76: {@code follow}) and the command stored the same word, so the
 * two cannot be told apart; both are read as {@code auto-mirror} (the robust side: an inversion that is right stays,
 * one that is wrong corrects itself after a few clicks).
 */
public final class ScreenPointerPref {
    public static final String KEY = "screen.pointer";
    public static final String AUTO = "auto", AUTO_MIRROR = "auto-mirror", SHADER = "shader", INVERTED = "inverted";

    /** What the player picks in Display (row "Shader": Auto / Standard = SHADER / Shader = MIRROR) or with {@code /screen shader}. */
    public enum Choice {
        AUTO("auto"), SHADER("shader"), MIRROR("mirror");
        private final String key;
        Choice(String key) { this.key = key; }
        /** Lang and widget key: auto, shader, mirror. */
        public String key() { return key; }
    }

    private ScreenPointerPref() { }

    /** One of {@link #AUTO}, {@link #AUTO_MIRROR}, {@link #SHADER}, {@link #INVERTED} for any stored text. */
    public static String normalize(String stored) {
        if (stored == null) return AUTO;
        return switch (stored.trim().toLowerCase(Locale.ROOT)) {
            case AUTO_MIRROR, "mirror", "follow" -> AUTO_MIRROR; // "mirror"/"follow": stored by the old detection
            case SHADER -> SHADER;
            case INVERTED -> INVERTED;
            default -> AUTO;
        };
    }

    /** Clicks are read at the inverted (unshaded) point. */
    public static boolean mirrors(String stored) {
        String mode = normalize(stored);
        return AUTO_MIRROR.equals(mode) || INVERTED.equals(mode);
    }

    /** Clicks are watched (in either direction); never for an explicit choice. */
    public static boolean detects(String stored) {
        String mode = normalize(stored);
        return AUTO.equals(mode) || AUTO_MIRROR.equals(mode);
    }

    public static Choice choice(String stored) {
        return switch (normalize(stored)) {
            case SHADER -> Choice.SHADER;
            case INVERTED -> Choice.MIRROR;
            default -> Choice.AUTO;
        };
    }

    /** A command word (English or German) as a choice, or null. */
    public static Choice parse(String word) {
        if (word == null) return null;
        return switch (word.trim().toLowerCase(Locale.ROOT)) {
            case "auto", "automatic", "automatisch" -> Choice.AUTO;
            case "shader", "normal" -> Choice.SHADER;
            case "mirror", "invert", "inverted", "gespiegelt", "invertiert", "umgekehrt", "follow", "server", "folgen" -> Choice.MIRROR;
            default -> null;
        };
    }

    /**
     * 0.88.2 (owner, T-783): a word of {@code /screen shader}, named after what each mode is for: {@code standard}
     * (also normal) = Core's normal pointer, {@code shader} (also inverted, mirror, invertiert, umgekehrt) = the
     * shader-pack mode with inverted controls. Unlike {@link #parse} (the 0.88.1 {@code /screen pointer}), "shader"
     * means the inverted mode here.
     */
    public static Choice parseShaderWord(String word) {
        if (word == null) return null;
        return switch (word.trim().toLowerCase(Locale.ROOT)) {
            case "auto", "automatic", "automatisch" -> Choice.AUTO;
            case "standard", "normal", "default" -> Choice.SHADER;
            case "shader", "shaderpack", "inverted", "invert", "mirror", "invertiert", "umgekehrt", "gespiegelt" -> Choice.MIRROR;
            default -> null;
        };
    }

    /** The mode word players see for a stored value: auto, auto (shader), standard, shader. */
    public static String shownMode(String stored) {
        return switch (normalize(stored)) {
            case AUTO_MIRROR -> "auto (shader)";
            case SHADER -> "standard";
            case INVERTED -> "shader";
            default -> "auto";
        };
    }

    /** The player's stored value, normalized. */
    public static String read(org.bukkit.plugin.Plugin core, org.bukkit.entity.Player player) {
        return normalize(Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.text(core, player, KEY, AUTO));
    }

    /** Saves the player's choice and applies it to his open screen at once; returns the stored value. */
    public static String choose(org.bukkit.plugin.Plugin core, org.bukkit.entity.Player player, Choice choice) {
        String next = store(choice, read(core, player));
        Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.setText(core, player, KEY, next);
        try { ScreenRuntime.get().refreshPointer(player); } catch (RuntimeException | LinkageError notRunning) { }
        return next;
    }

    /** The value to store for {@code choice}; picking Auto again keeps an inversion auto already found. */
    public static String store(Choice choice, String stored) {
        return switch (choice) {
            case SHADER -> SHADER;
            case MIRROR -> INVERTED;
            case AUTO -> AUTO_MIRROR.equals(normalize(stored)) ? AUTO_MIRROR : AUTO;
        };
    }
}
