package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ModelSweepTest {
    final UUID liveHitbox = UUID.randomUUID(), taggedHitbox = UUID.randomUUID();
    final UUID knownBone = UUID.randomUUID(), orphanBone = UUID.randomUUID(), staleBone = UUID.randomUUID();

    @Test void givenBoneWithoutLiveModel_whenSwept_thenRemoved() {
        ModelSweep.Plan plan = ModelSweep.plan(
                List.of(new ModelSweep.BoneEntity(knownBone, liveHitbox), new ModelSweep.BoneEntity(orphanBone, UUID.randomUUID()),
                        new ModelSweep.BoneEntity(staleBone, liveHitbox)),
                List.of(), Set.of(liveHitbox)::contains, Set.of(knownBone)::contains);
        assertEquals(List.of(orphanBone, staleBone), plan.removeBones());
        assertTrue(plan.rebuild().isEmpty());
    }

    @Test void givenTaggedHitboxWithoutModel_whenSwept_thenRebuilt() {
        ModelSweep.Plan plan = ModelSweep.plan(List.of(),
                List.of(new ModelSweep.HitboxEntity(taggedHitbox, "bloodmoon:herald", true), new ModelSweep.HitboxEntity(liveHitbox, "bloodmoon:herald", true),
                        new ModelSweep.HitboxEntity(UUID.randomUUID(), "bloodmoon:herald", false)),
                Set.of(liveHitbox)::contains, id -> false);
        assertEquals(List.of(taggedHitbox), plan.rebuild());
    }
}
