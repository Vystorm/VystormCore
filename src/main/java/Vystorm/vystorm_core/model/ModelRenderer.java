package Vystorm.vystorm_core.model;

import java.util.Map;
import org.bukkit.entity.Player;

/**
 * Shows models to players. Core's own backend uses display entities riding the mob; bridges hand the model to
 * ModelEngine or BetterModel; a packet backend can follow without plugin changes. Server thread only.
 *
 * @since 0.75.0
 */
public interface ModelRenderer {
    /** Creates what shows the model. */
    void spawn(ModelInstance instance);

    /** Moves the changed bones; the client interpolates over {@code interpolationTicks}. */
    void update(ModelInstance instance, Map<String, BonePose> changed, int interpolationTicks);

    /** Removes everything the model showed. */
    void remove(ModelInstance instance);

    /** A player near the model got or lost Core's pack ({@link ModelVisibility}). */
    void viewerChanged(ModelInstance instance, Player viewer, boolean hasPack);

    /** Shows or hides one bone. */
    default void boneVisible(ModelInstance instance, String bone, boolean visible) {}

    /** Turns the hurt flash on or off. */
    default void flash(ModelInstance instance, boolean on) {}

    /** An animation started (bridges forward it to their own animation calls). */
    default void animationStarted(ModelInstance instance, String animation, PlayOptions options) {}

    /** An animation stopped. */
    default void animationStopped(ModelInstance instance, String animation) {}

    /** False when this renderer samples animations itself (bridges): then Core sends no bone updates. */
    default boolean wantsPoses() { return true; }

    /** Per model: false when this renderer animates that model itself. Defaults to {@link #wantsPoses()}. */
    default boolean wantsPoses(ModelInstance instance) { return wantsPoses(); }
}
