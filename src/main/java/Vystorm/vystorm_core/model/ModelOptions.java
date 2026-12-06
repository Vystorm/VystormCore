package Vystorm.vystorm_core.model;

/**
 * How a model is put on a mob.
 *
 * @param hideHitbox  make the mob itself invisible (players without Core's pack still see it)
 * @param autoStates  play {@code idle}/{@code walk}/{@code attack}/{@code hurt}/{@code death} by themselves
 * @param scale       size factor of the model
 * @param scaleHitbox also scale the mob (scale attribute, 1.20.5+) to the model's {@code hitbox} bone; off keeps the
 *                    mob's own size (for example so it still fits through gates)
 * @since 0.75.0
 */
public record ModelOptions(boolean hideHitbox, boolean autoStates, float scale, boolean scaleHitbox) {
    /** Hidden hitbox, automatic states, scale 1, mob keeps its size. */
    public static final ModelOptions DEFAULTS = new ModelOptions(true, true, 1f, false);

    public ModelOptions {
        if (!(scale > 0) || scale > 16) throw new IllegalArgumentException("scale must be in (0, 16]: " + scale);
    }

    /** Without hitbox scaling. */
    public ModelOptions(boolean hideHitbox, boolean autoStates, float scale) { this(hideHitbox, autoStates, scale, false); }

    /** Text form kept on the mob so the model can be rebuilt after a chunk load. */
    String encode() { return hideHitbox + ";" + autoStates + ";" + scale + ";" + scaleHitbox; }

    /** Reads {@link #encode()}; anything broken gives {@link #DEFAULTS}. */
    static ModelOptions decode(String text) {
        if (text == null) return DEFAULTS;
        String[] parts = text.split(";");
        try {
            return new ModelOptions(Boolean.parseBoolean(parts[0]), Boolean.parseBoolean(parts[1]), Float.parseFloat(parts[2]),
                    parts.length > 3 && Boolean.parseBoolean(parts[3]));
        } catch (RuntimeException broken) {
            return DEFAULTS;
        }
    }
}
