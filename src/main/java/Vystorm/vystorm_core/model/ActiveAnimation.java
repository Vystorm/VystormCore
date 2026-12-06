package Vystorm.vystorm_core.model;

/**
 * An animation being played.
 *
 * @param anim        the animation
 * @param timeSeconds time since it started (loops wrap, once/hold clamp)
 * @param weight      0..1, for blending in and out
 * @since 0.75.0
 */
public record ActiveAnimation(BbAnimation anim, float timeSeconds, float weight) {}
