package Vystorm.vystorm_core.model;

import java.util.List;
import java.util.Map;

/**
 * A model baked for the resource pack.
 *
 * @param id        {@code namespace:id}
 * @param source    the parsed model (animations, hitbox size)
 * @param packFiles pack path to file content (textures, item models, 1.21.4+ item definitions)
 * @param bones     shown bones, parents before children
 * @since 0.75.0
 */
public record BakedModel(String id, BbModel source, Map<String, byte[]> packFiles, List<BakedBone> bones) {
    public BakedModel {
        packFiles = Map.copyOf(packFiles);
        bones = List.copyOf(bones);
    }

    /** The bone of that name, or null. */
    public BakedBone bone(String name) {
        for (BakedBone bone : bones) if (bone.name().equals(name)) return bone;
        return null;
    }
}
