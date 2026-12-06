package Vystorm.vystorm_core.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * What to clean up when entities load: bone entities nobody owns are removed, mobs that carry a model id but have no
 * model are rebuilt. Pure.
 *
 * @since 0.75.0
 */
public final class ModelSweep {
    /** A bone entity (tag {@code vystorm_core:model_bone}) and the mob it belongs to. */
    public record BoneEntity(UUID entity, UUID hitbox) {}

    /** A mob with the tag {@code vystorm_core:model}. */
    public record HitboxEntity(UUID entity, String modelId, boolean alive) {}

    public record Plan(List<UUID> removeBones, List<UUID> rebuild) {}

    private ModelSweep() {}

    /**
     * @param hasModel  true for a mob with a running model
     * @param knownBone true for a bone entity a running model shows right now
     */
    public static Plan plan(Collection<BoneEntity> bones, Collection<HitboxEntity> hitboxes, Predicate<UUID> hasModel, Predicate<UUID> knownBone) {
        List<UUID> remove = new ArrayList<>();
        for (BoneEntity bone : bones) if (!hasModel.test(bone.hitbox()) || !knownBone.test(bone.entity())) remove.add(bone.entity());
        List<UUID> rebuild = new ArrayList<>();
        for (HitboxEntity hitbox : hitboxes) if (hitbox.alive() && hitbox.modelId() != null && !hasModel.test(hitbox.entity())) rebuild.add(hitbox.entity());
        return new Plan(remove, rebuild);
    }
}
