package Vystorm.vystorm_core.model;

import java.util.Map;
import org.joml.Vector3f;

/**
 * One cube of a bone, absolute model pixels ({@code inflate} already applied).
 *
 * @param from     lower corner
 * @param to       upper corner
 * @param origin   rotation point
 * @param rotation degrees (Blockbench order: X, then Y, then Z)
 * @param faces    by direction ({@code north}, {@code east}, {@code south}, {@code west}, {@code up}, {@code down});
 *                 faces without a texture are left out
 * @since 0.75.0
 */
public record BbCube(Vector3f from, Vector3f to, Vector3f origin, Vector3f rotation, Map<String, BbFace> faces) {
    public BbCube { faces = Map.copyOf(faces); }
}
