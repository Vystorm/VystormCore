package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class AnimationSamplerTest {
    /** Yaw 180: the mob faces north, like the model in Blockbench, so model space and world axes agree. */
    static final float MODEL_SPACE = 180f;

    static BakedModel model(String bones, String animations) {
        String json = "{\"outliner\":[" + bones + "],\"animations\":[" + animations + "]}";
        return ModelBaker.bake(BbModelParser.parse("t:m", new StringReader(json)), "t");
    }

    static String anim(String name, String loop, float length, String bone, String channel, String keyframes) {
        return "{\"name\":\"" + name + "\",\"loop\":\"" + loop + "\",\"length\":" + length + ",\"animators\":{\"" + bone
                + "\":{\"name\":\"" + bone + "\",\"type\":\"bone\",\"keyframes\":[" + keyframes.replace("CH", channel) + "]}}}";
    }

    static String key(float time, float x, float y, float z, String interp) {
        return "{\"channel\":\"CH\",\"time\":" + time + ",\"interpolation\":\"" + interp + "\",\"data_points\":[{\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z + "}]}";
    }

    static float angleDeg(Quaternionf q) { return (float) Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(q.w)))); }

    static void near(Vector3f expected, Vector3f actual) {
        assertTrue(expected.distance(actual) < 1e-4, "expected " + expected + " but was " + actual);
    }

    @Test void givenLinearKeys_whenSampledHalfway_thenHalfTheAngle() {
        BakedModel m = model("{\"name\":\"a\",\"origin\":[0,0,0],\"children\":[]}",
                anim("spin", "once", 1, "a", "rotation", key(0, 0, 0, 0, "linear") + "," + key(1, 0, 0, 90, "linear")));
        Map<String, BonePose> poses = AnimationSampler.sample(m, List.of(new ActiveAnimation(m.source().animations().get("spin"), 0.5f, 1)), MODEL_SPACE);
        assertEquals(45f, angleDeg(poses.get("a").rotation()), 1e-3);
    }

    @Test void givenCatmullromKeys_whenSampledAtKeys_thenKeyValues() throws Exception {
        BbTrack head = BbModelParserTest.golem().animations().get("idle").tracks().get("head");
        near(new Vector3f(10, 0, 0), AnimationSampler.value(head.rotation(), 1.0f, 0));
        near(new Vector3f(0, 0, 0), AnimationSampler.value(head.rotation(), 0f, 0));
        Vector3f between = AnimationSampler.value(head.rotation(), 0.5f, 0);
        assertTrue(between.x > 0 && between.x < 10, "between the keys: " + between);
    }

    @Test void givenStepKey_whenSampledBeforeNext_thenHolds() {
        List<Keyframe> keys = List.of(new Keyframe(0, new Vector3f(1, 2, 3), Interp.STEP), new Keyframe(1, new Vector3f(9, 9, 9), Interp.LINEAR));
        near(new Vector3f(1, 2, 3), AnimationSampler.value(keys, 0.9f, 0));
        near(new Vector3f(9, 9, 9), AnimationSampler.value(keys, 1.0f, 0));
        near(new Vector3f(7, 7, 7), AnimationSampler.value(List.of(), 0.5f, 7));
    }

    @Test void givenParentRotated_whenSampled_thenChildMovesWithIt() {
        String bones = "{\"name\":\"body\",\"origin\":[0,0,0],\"children\":[{\"name\":\"head\",\"origin\":[16,0,0],\"children\":[]}]}";
        BakedModel m = model(bones, anim("turn", "hold", 1, "body", "rotation", key(0, 0, 90, 0, "linear")));
        Map<String, BonePose> rest = AnimationSampler.sample(m, List.of(), MODEL_SPACE);
        near(new Vector3f(1, 0, 0), rest.get("head").translation());
        Map<String, BonePose> turned = AnimationSampler.sample(m, List.of(new ActiveAnimation(m.source().animations().get("turn"), 0, 1)), MODEL_SPACE);
        // Blockbench mirrors keyframe Y rotation: 90 in the file turns the body by -90 degrees around Y
        near(new Vector3f(0, 0, 1), turned.get("head").translation());
        assertEquals(90f, angleDeg(turned.get("head").rotation()), 1e-3);
    }

    @Test void givenBodyYaw_whenSampled_thenEveryBoneTurns() {
        BakedModel m = model("{\"name\":\"nose\",\"origin\":[0,0,-16],\"children\":[]}", "");
        near(new Vector3f(0, 0, -1), AnimationSampler.sample(m, List.of(), 180f).get("nose").translation());
        near(new Vector3f(-1, 0, 0), AnimationSampler.sample(m, List.of(), 90f).get("nose").translation());
        near(new Vector3f(0, 0, 1), AnimationSampler.sample(m, List.of(), 0f).get("nose").translation());
    }

    @Test void givenPositionAndScaleKeys_whenSampled_thenMovedAndScaled() {
        BakedModel m = model("{\"name\":\"a\",\"origin\":[0,0,0],\"children\":[]}",
                anim("lift", "hold", 1, "a", "position", key(0, 0, 16, 0, "linear")) + ","
                        + anim("grow", "hold", 1, "a", "scale", key(0, 2, 2, 2, "linear")));
        Map<String, BonePose> poses = AnimationSampler.sample(m, List.of(
                new ActiveAnimation(m.source().animations().get("lift"), 0, 1),
                new ActiveAnimation(m.source().animations().get("grow"), 0, 0.5f)), MODEL_SPACE);
        near(new Vector3f(0, 1, 0), poses.get("a").translation());
        near(new Vector3f(1.5f, 1.5f, 1.5f), poses.get("a").scale());
    }

    @Test void givenSamePose_whenCompared_thenUnchanged() {
        BonePose a = new BonePose(new Vector3f(1, 2, 3), new Quaternionf(), new Vector3f(1, 1, 1));
        assertFalse(AnimationSampler.changed(a, new BonePose(new Vector3f(1, 2, 3.005f), new Quaternionf(), new Vector3f(1, 1, 1))));
        assertTrue(AnimationSampler.changed(a, new BonePose(new Vector3f(1, 2, 3.02f), new Quaternionf(), new Vector3f(1, 1, 1))));
        assertFalse(AnimationSampler.changed(a, new BonePose(new Vector3f(1, 2, 3), new Quaternionf().rotateY((float) Math.toRadians(0.3)), new Vector3f(1, 1, 1))));
        assertTrue(AnimationSampler.changed(a, new BonePose(new Vector3f(1, 2, 3), new Quaternionf().rotateY((float) Math.toRadians(1)), new Vector3f(1, 1, 1))));
        assertTrue(AnimationSampler.changed(a, new BonePose(new Vector3f(1, 2, 3), new Quaternionf(), new Vector3f(1.1f, 1, 1))));
        assertTrue(AnimationSampler.changed(null, a));
    }

    @Test void givenLoop_whenPastTheEnd_thenWraps() throws Exception {
        BakedModel m = ModelBaker.bake(BbModelParserTest.golem(), "vystorm_core");
        BbAnimation idle = m.source().animations().get("idle");
        BonePose wrapped = AnimationSampler.sample(m, List.of(new ActiveAnimation(idle, 2.25f, 1)), 0).get("head");
        BonePose early = AnimationSampler.sample(m, List.of(new ActiveAnimation(idle, 0.25f, 1)), 0).get("head");
        assertFalse(AnimationSampler.changed(wrapped, early));
        assertEquals(0.25f, AnimationSampler.localTime(idle, 2.25f), 1e-5);
        BbAnimation attack = m.source().animations().get("attack");
        assertEquals(1.0f, AnimationSampler.localTime(attack, 3f), 1e-5, "once clamps at the end");
    }

    @Test void givenBakedScale_whenSampled_thenPoseScaleIncludesIt() {
        String big = "{\"elements\":[{\"uuid\":\"c\",\"from\":[-48,0,-2],\"to\":[48,4,2],\"origin\":[0,0,0],\"faces\":{}}],"
                + "\"outliner\":[{\"name\":\"blade\",\"uuid\":\"g\",\"origin\":[0,0,0],\"children\":[\"c\"]}]}";
        BakedModel m = ModelBaker.bake(BbModelParser.parse("t:big", new StringReader(big)), "t");
        near(new Vector3f(2, 2, 2), AnimationSampler.sample(m, List.of(), MODEL_SPACE).get("blade").scale());
    }
}
