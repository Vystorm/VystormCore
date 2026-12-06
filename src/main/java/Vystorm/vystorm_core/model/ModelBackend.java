package Vystorm.vystorm_core.model;

import java.util.Locale;

/**
 * Which backend shows the models (Core {@code config.yml} {@code models.backend}): Core's own display entities, or
 * the same {@code .bbmodel} handed to ModelEngine or BetterModel when installed. Plugins see no difference.
 *
 * @since 0.75.0
 */
public enum ModelBackend {
    /** A bridge plugin when one is installed (ModelEngine first), else own. */
    AUTO,
    /** Core's display entities. */
    OWN,
    /** ModelEngine, if installed; else own. */
    MODELENGINE,
    /** BetterModel, if installed; else own. */
    BETTERMODEL;

    /** The backend that will really run. */
    public static ModelBackend choose(ModelBackend configured, boolean modelEngineInstalled, boolean betterModelInstalled) {
        if (configured == null) return OWN;
        return switch (configured) {
            case OWN -> OWN;
            case AUTO -> modelEngineInstalled ? MODELENGINE : betterModelInstalled ? BETTERMODEL : OWN;
            case MODELENGINE -> modelEngineInstalled ? MODELENGINE : OWN;
            case BETTERMODEL -> betterModelInstalled ? BETTERMODEL : OWN;
        };
    }

    /** The config value; anything unknown is {@link #OWN}. */
    public static ModelBackend parse(String text) {
        if (text == null) return OWN;
        try { return valueOf(text.trim().toUpperCase(Locale.ROOT).replace("-", "").replace("_", "")); }
        catch (IllegalArgumentException unknown) { return OWN; }
    }
}
