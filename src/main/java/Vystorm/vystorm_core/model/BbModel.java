package Vystorm.vystorm_core.model;

import java.util.List;
import java.util.Map;

/**
 * A parsed Blockbench model ({@code .bbmodel}, format 4.x, "generic"/free or "java block"). Coordinates are Blockbench
 * pixels (16 = one block), absolute in model space with the feet at y 0 and the model centred on x/z 0. Models face
 * north (-Z) in Blockbench, like ModelEngine models.
 *
 * @param id           {@code namespace:id}
 * @param bones        all bones (outliner groups), parents before children; includes {@code hitbox} and {@code hit_*}
 * @param textures     embedded textures in file order (face texture indexes point here)
 * @param animations   by name
 * @param hitboxWidth  blocks: from the cube of a bone named {@code hitbox}, else 1
 * @param hitboxHeight blocks: from the cube of a bone named {@code hitbox}, else 2
 * @since 0.75.0
 */
public record BbModel(String id, List<BbBone> bones, List<BbTexture> textures, Map<String, BbAnimation> animations,
                      float hitboxWidth, float hitboxHeight) {
    public BbModel {
        bones = List.copyOf(bones);
        textures = List.copyOf(textures);
        animations = Map.copyOf(animations);
    }

    /** The namespace part of the id. */
    public String namespace() { return id.substring(0, id.indexOf(':')); }

    /** The part after the colon. */
    public String name() { return id.substring(id.indexOf(':') + 1); }
}
