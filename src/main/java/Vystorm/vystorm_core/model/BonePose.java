package Vystorm.vystorm_core.model;

import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where a bone's display sits, relative to the hitbox's feet, axes of the world (the body yaw is already in it).
 *
 * @param translation blocks
 * @param rotation    world rotation of the bone
 * @param scale       scale of the item model (animation scale times the baked scale)
 * @since 0.75.0
 */
public record BonePose(Vector3f translation, Quaternionf rotation, Vector3f scale) {}
