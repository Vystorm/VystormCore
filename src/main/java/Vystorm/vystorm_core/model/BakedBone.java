package Vystorm.vystorm_core.model;

import org.joml.Vector3f;

/**
 * One bone ready to show: one item model (or none), its place in the hierarchy and how the item model is scaled.
 *
 * @param name      bone name; a cube split off for its rotation is {@code <bone>#<n>}
 * @param parent    parent bone name, null for a root bone
 * @param assetKey  item model key ({@code ns:model/<id>/<bone>}), null for bones without own cubes and {@code hit_*}
 * @param pivot     rotation point, absolute model pixels
 * @param scale     the item model is this many times smaller than the bone; the display scales it back up
 * @param rotation  rest rotation in degrees (Blockbench order X, Y, Z)
 * @param hitSize   {@code hit_*} bones: box size in blocks, else null
 * @param hitCenter {@code hit_*} bones: box centre in model pixels, else null
 * @since 0.75.0
 */
public record BakedBone(String name, String parent, String assetKey, Vector3f pivot, float scale, Vector3f rotation,
                        Vector3f hitSize, Vector3f hitCenter) {
    public BakedBone(String name, String parent, String assetKey, Vector3f pivot, float scale) {
        this(name, parent, assetKey, pivot, scale, new Vector3f(), null, null);
    }

    /** A {@code hit_*} bone: an invisible interaction box that forwards hits to the hitbox. */
    public boolean hitBone() { return hitSize != null; }

    /**
     * Shown at full brightness (block and sky light 15), for glowing parts: bones whose name contains {@code core} or
     * {@code glow} (a split-off cube follows its bone's name).
     */
    public boolean glow() {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("core") || n.contains("glow");
    }
}
