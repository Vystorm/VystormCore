package Vystorm.vystorm_core.model;

/**
 * How an animation is played.
 *
 * @param mode       once, loop or hold; null = the animation's own mode from Blockbench
 * @param speed      time factor (1 = as made)
 * @param blendTicks ticks to fade the animation in (0 = at once)
 * @since 0.75.0
 */
public record PlayOptions(LoopMode mode, float speed, int blendTicks) {
    /** The animation's own mode, speed 1, fade in over 3 ticks. */
    public static final PlayOptions DEFAULTS = new PlayOptions(null, 1f, 3);

    public PlayOptions {
        if (!(speed > 0)) throw new IllegalArgumentException("speed must be positive: " + speed);
        blendTicks = Math.max(0, blendTicks);
    }

    public static PlayOptions once() { return new PlayOptions(LoopMode.ONCE, 1f, 3); }

    public static PlayOptions loop() { return new PlayOptions(LoopMode.LOOP, 1f, 3); }

    public static PlayOptions hold() { return new PlayOptions(LoopMode.HOLD, 1f, 3); }

    public PlayOptions speed(float factor) { return new PlayOptions(mode, factor, blendTicks); }
}
