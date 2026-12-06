package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class EntityModelRendererTest {
    @Test void givenBonePose_whenTransformed_thenRightRotationCancelsTheClientItemTurn() {
        BonePose pose = new BonePose(new Vector3f(0, 1, 0), new Quaternionf().rotationZ((float) Math.toRadians(50)), new Vector3f(1));
        Transformation t = EntityModelRenderer.transformation(pose, 1, new Vector3f());
        // the client draws the item model turned 180 degrees around Y (ItemDisplayRenderer)
        Quaternionf client = new Quaternionf().rotationY((float) Math.PI);
        Vector3f leg = new Vector3f(1, 0, 0);
        Vector3f shown = t.getLeftRotation().transform(t.getRightRotation().transform(client.transform(new Vector3f(leg))));
        Vector3f expected = pose.rotation().transform(new Vector3f(leg));
        assertTrue(expected.distance(shown) < 1e-5, "expected " + expected + " but was " + shown);
        assertTrue(shown.y > 0.7f, "a leg raised 50 degrees around Z must point up, was " + shown);
    }
}
