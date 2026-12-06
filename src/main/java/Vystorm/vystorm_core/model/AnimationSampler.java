package Vystorm.vystorm_core.model;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Samples the animations of a model into one pose per bone. Follows Blockbench: bones rotate X first, then Y, then Z;
 * keyframe rotations mirror X and Y and keyframe positions mirror X against the rest values; the hierarchy is
 * flattened and the body yaw folded into every bone (display entities riding a mob do not turn with it). Models face
 * north (-Z) in Blockbench, so a mob with yaw 180 shows the model as drawn. Pure, any thread.
 *
 * @since 0.75.0
 */
public final class AnimationSampler {
    private static final float MOVE = 0.01f;
    private static final double TURN = Math.toRadians(0.5);
    private static final float GROW = 0.01f;

    private AnimationSampler() {}

    /**
     * One pose per shown bone ({@code hit_*} bones: the centre of their box).
     *
     * @param bodyYawDeg the hitbox's body yaw in degrees (Minecraft: 0 = south)
     */
    public static Map<String, BonePose> sample(BakedModel model, List<ActiveAnimation> active, float bodyYawDeg) {
        Map<String, Matrix4f> world = new HashMap<>();
        Map<String, Vector3f> pivots = new HashMap<>();
        Map<String, BonePose> out = new LinkedHashMap<>();
        Matrix4f root = new Matrix4f().rotateY((float) Math.toRadians(180.0 - bodyYawDeg));
        for (BakedBone bone : model.bones()) {
            Vector3f rotation = new Vector3f(bone.rotation());
            Vector3f position = new Vector3f();
            Vector3f scale = new Vector3f(1);
            for (ActiveAnimation a : active) {
                if (a.weight() <= 0) continue;
                BbTrack track = a.anim().tracks().get(trackName(bone.name()));
                if (track == null || bone.name().indexOf('#') >= 0) continue;
                float t = localTime(a.anim(), a.timeSeconds());
                Vector3f r = value(track.rotation(), t, 0), p = value(track.position(), t, 0), s = value(track.scale(), t, 1);
                rotation.add(-r.x * a.weight(), -r.y * a.weight(), r.z * a.weight());
                position.add(-p.x * a.weight(), p.y * a.weight(), p.z * a.weight());
                scale.add((s.x - 1) * a.weight(), (s.y - 1) * a.weight(), (s.z - 1) * a.weight());
            }
            Vector3f parentPivot = bone.parent() == null ? new Vector3f() : pivots.getOrDefault(bone.parent(), new Vector3f());
            Matrix4f parent = bone.parent() == null ? root : world.getOrDefault(bone.parent(), root);
            Vector3f offset = new Vector3f(bone.pivot()).sub(parentPivot).add(position).div(16f);
            Matrix4f local = new Matrix4f().translate(offset).rotate(euler(rotation)).scale(scale);
            Matrix4f mine = new Matrix4f(parent).mul(local);
            world.put(bone.name(), mine);
            pivots.put(bone.name(), bone.pivot());
            Vector3f translation = new Vector3f();
            if (bone.hitBone()) mine.transformPosition(new Vector3f(bone.hitCenter()).sub(bone.pivot()).div(16f), translation);
            else mine.getTranslation(translation);
            Vector3f worldScale = mine.getScale(new Vector3f()).mul(bone.scale());
            out.put(bone.name(), new BonePose(translation, mine.getNormalizedRotation(new Quaternionf()), worldScale));
        }
        return out;
    }

    /** Animations address the bone itself; a split-off cube ({@code bone#n}) follows its bone through the hierarchy. */
    private static String trackName(String bone) { return bone; }

    /** Blockbench Euler order: X first, then Y, then Z. */
    static Quaternionf euler(Vector3f degrees) {
        return new Quaternionf().rotateZ((float) Math.toRadians(degrees.z)).rotateY((float) Math.toRadians(degrees.y)).rotateX((float) Math.toRadians(degrees.x));
    }

    /** The time inside the animation: loops wrap, once and hold stop at the end. */
    public static float localTime(BbAnimation anim, float time) {
        float length = anim.lengthSeconds();
        if (length <= 0) return 0;
        if (anim.loop() == LoopMode.LOOP) {
            float t = time % length;
            return t < 0 ? t + length : t;
        }
        return Math.max(0, Math.min(length, time));
    }

    /** The value of a channel at {@code t}; {@code fallback} on all axes for an empty channel. */
    static Vector3f value(List<Keyframe> keys, float t, float fallback) {
        if (keys.isEmpty()) return new Vector3f(fallback);
        Keyframe first = keys.getFirst(), last = keys.getLast();
        if (t <= first.time()) return new Vector3f(first.value());
        if (t >= last.time()) return new Vector3f(last.value());
        int i = 0;
        while (i < keys.size() - 2 && keys.get(i + 1).time() <= t) i++;
        Keyframe a = keys.get(i), b = keys.get(i + 1);
        float span = b.time() - a.time();
        float alpha = span <= 0 ? 1 : (t - a.time()) / span;
        if (a.interp() == Interp.STEP) return new Vector3f(a.value());
        if (a.interp() == Interp.CATMULLROM || b.interp() == Interp.CATMULLROM) {
            Vector3f p0 = keys.get(Math.max(0, i - 1)).value(), p3 = keys.get(Math.min(keys.size() - 1, i + 2)).value();
            return new Vector3f(catmull(p0.x, a.value().x, b.value().x, p3.x, alpha), catmull(p0.y, a.value().y, b.value().y, p3.y, alpha),
                    catmull(p0.z, a.value().z, b.value().z, p3.z, alpha));
        }
        return new Vector3f(a.value()).lerp(b.value(), alpha);
    }

    private static float catmull(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t, t3 = t2 * t;
        return 0.5f * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    /** True when the pose moved more than 0.01 blocks, turned more than 0.5 degrees or changed its scale by 0.01. */
    public static boolean changed(BonePose a, BonePose b) {
        if (a == null || b == null) return true;
        if (a.translation().distance(b.translation()) > MOVE) return true;
        Quaternionf p = a.rotation(), q = b.rotation();
        double norms = Math.sqrt((p.x * p.x + p.y * p.y + p.z * p.z + p.w * p.w) * (q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w));
        float dot = (float) Math.abs((p.x * q.x + p.y * q.y + p.z * q.z + p.w * q.w) / norms);
        if (2 * Math.acos(Math.min(1f, dot)) > TURN) return true;
        Vector3f d = new Vector3f(a.scale()).sub(b.scale()).absolute();
        return d.x > GROW || d.y > GROW || d.z > GROW;
    }
}
