package Vystorm.vystorm_core.model;

import org.bukkit.entity.LivingEntity;

/**
 * A model on a mob ({@code api.mobs().models().apply(..)}). Server thread only.
 *
 * @since 0.75.0
 */
public interface ModelHandle {
    /** One bone of the model. */
    interface Bone {
        String name();

        /** Shows or hides the bone (and its split-off cubes). */
        Bone visible(boolean visible);

        boolean visible();
    }

    /** Plays an animation; false when the model has none of that name (nothing happens). Restarts it if playing. */
    boolean play(String animation, PlayOptions options);

    /** {@link #play(String, PlayOptions)} with {@link PlayOptions#DEFAULTS}. */
    default boolean play(String animation) { return play(animation, PlayOptions.DEFAULTS); }

    /** Stops an animation. */
    void stop(String animation);

    /** True while the animation plays. */
    boolean playing(String animation);

    /** The bone of that name (an unknown name gives a bone that does nothing). */
    Bone bone(String name);

    /**
     * Calls {@code callback} on the server thread when the animation reaches {@code tick} (ticks since it started,
     * each loop again), for example the hit frame of an attack.
     */
    void onFrame(String animation, int tick, Runnable callback);

    /** Removes the model; the mob stays (and becomes visible again). */
    void remove();

    /** The mob that carries the model. */
    LivingEntity hitbox();

    /** {@code namespace:id} of the model. */
    String modelId();
}
