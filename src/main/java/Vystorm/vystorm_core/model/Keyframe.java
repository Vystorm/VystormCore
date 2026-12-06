package Vystorm.vystorm_core.model;

import org.joml.Vector3f;

/**
 * One keyframe.
 *
 * @param time   seconds
 * @param value  x, y, z
 * @param interp how the segment after this keyframe is interpolated
 * @since 0.75.0
 */
public record Keyframe(float time, Vector3f value, Interp interp) {}
