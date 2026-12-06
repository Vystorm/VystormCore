package Vystorm.vystorm_core.model;

/**
 * One cube face.
 *
 * @param uv       u1, v1, u2, v2 in texture UV pixels
 * @param texture  index into {@link BbModel#textures()}
 * @param rotation UV rotation 0, 90, 180 or 270
 * @since 0.75.0
 */
public record BbFace(float[] uv, int texture, int rotation) {}
