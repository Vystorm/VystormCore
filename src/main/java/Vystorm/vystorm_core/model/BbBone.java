package Vystorm.vystorm_core.model;

import java.util.List;
import org.joml.Vector3f;

/**
 * One bone (Blockbench outliner group).
 *
 * @param name     unique bone name
 * @param parent   parent bone name, null for a root bone
 * @param pivot    rotation point, absolute model pixels
 * @param rotation rest rotation in degrees (Blockbench order: X first, then Y, then Z)
 * @param cubes    the bone's own cubes (not those of child bones)
 * @since 0.75.0
 */
public record BbBone(String name, String parent, Vector3f pivot, Vector3f rotation, List<BbCube> cubes) {
    public BbBone { cubes = List.copyOf(cubes); }
}
