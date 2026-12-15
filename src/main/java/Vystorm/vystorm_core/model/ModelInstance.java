package Vystorm.vystorm_core.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.LivingEntity;

/**
 * One model on one mob: the running animations, the last poses sent and what the renderer keeps. Renderers read it;
 * plugins use it as {@link ModelHandle}. Server thread only.
 *
 * @since 0.75.0
 */
public final class ModelInstance implements ModelHandle {
    /** An animation being played. */
    static final class Playing {
        final BbAnimation anim;
        final PlayOptions options;
        final LoopMode mode;
        final long start;
        long lastTick = -1;

        Playing(BbAnimation anim, PlayOptions options, long start) {
            this.anim = anim;
            this.options = options;
            this.mode = options.mode() == null ? anim.loop() : options.mode();
            this.start = start;
        }

        int lengthTicks() { return Math.max(1, Math.round(anim.lengthSeconds() * 20f / options.speed())); }
    }

    private record Frame(int tick, Runnable callback) {}

    private final BakedModel model;
    private final LivingEntity hitbox;
    private final ModelOptions options;
    private final ModelRuntime runtime;
    final Map<String, Playing> playing = new LinkedHashMap<>();
    private final Map<String, List<Frame>> frames = new HashMap<>();
    final Map<String, BonePose> sent = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();
    private final Set<UUID> vanillaViewers = new HashSet<>();
    long lastUpdate = Long.MIN_VALUE / 2;
    boolean dying;
    long removeAt = Long.MAX_VALUE;
    long flashUntil = -1;
    volatile boolean removed;
    /** Folia: a tick of this model is queued on its mob's thread. */
    volatile boolean tickQueued;
    private Object rendererState;

    public ModelInstance(BakedModel model, LivingEntity hitbox, ModelOptions options, ModelRuntime runtime) {
        this.model = model;
        this.hitbox = hitbox;
        this.options = options;
        this.runtime = runtime;
    }

    public BakedModel model() { return model; }

    public ModelOptions options() { return options; }

    @Override public LivingEntity hitbox() { return hitbox; }

    @Override public String modelId() { return model.id(); }

    /** Bones hidden by the plugin. */
    public Set<String> hiddenBones() { return Set.copyOf(hidden); }

    /** Players who see the vanilla mob instead of the model (no pack). */
    public Set<UUID> vanillaViewers() { return vanillaViewers; }

    /** Free slot for the renderer (its entities). */
    public Object rendererState() { return rendererState; }

    public void rendererState(Object state) { this.rendererState = state; }

    /** The last poses sent, by bone. */
    public Map<String, BonePose> sentPoses() { return Map.copyOf(sent); }

    @Override public boolean play(String animation, PlayOptions options) {
        BbAnimation anim = animation == null ? null : model.source().animations().get(animation);
        if (anim == null || removed) return false;
        Playing p = new Playing(anim, options == null ? PlayOptions.DEFAULTS : options, runtime.currentTick());
        playing.remove(animation);
        playing.put(animation, p);
        runtime.started(this, animation, p.options);
        return true;
    }

    @Override public void stop(String animation) {
        if (playing.remove(animation) != null) runtime.stopped(this, animation);
    }

    @Override public boolean playing(String animation) { return playing.containsKey(animation); }

    @Override public Bone bone(String name) {
        boolean known = model.bone(name) != null;
        return new Bone() {
            @Override public String name() { return name; }

            @Override public Bone visible(boolean visible) {
                if (!known) return this;
                boolean changed = visible ? hidden.remove(name) : hidden.add(name);
                if (changed) runtime.boneVisible(ModelInstance.this, name, visible);
                return this;
            }

            @Override public boolean visible() { return !hidden.contains(name); }
        };
    }

    @Override public void onFrame(String animation, int tick, Runnable callback) {
        frames.computeIfAbsent(animation, a -> new ArrayList<>()).add(new Frame(tick, callback));
    }

    @Override public void remove() { runtime.detach(this); }

    /** The active animations at a tick, with fade-in weights. */
    List<ActiveAnimation> active(long tick) {
        List<ActiveAnimation> out = new ArrayList<>(playing.size());
        for (Playing p : playing.values()) {
            long elapsed = Math.max(0, tick - p.start);
            float weight = p.options.blendTicks() <= 0 ? 1f : Math.min(1f, (elapsed + 1) / (float) p.options.blendTicks());
            float seconds = elapsed / 20f * p.options.speed();
            BbAnimation anim = p.mode == p.anim.loop() ? p.anim : new BbAnimation(p.anim.name(), p.mode, p.anim.lengthSeconds(), p.anim.tracks());
            out.add(new ActiveAnimation(anim, seconds, weight));
        }
        return out;
    }

    /** Fires frame callbacks and ends finished once-animations. */
    void advance(long tick) {
        for (Map.Entry<String, Playing> e : new ArrayList<>(playing.entrySet())) {
            Playing p = e.getValue();
            long elapsed = tick - p.start;
            int length = p.lengthTicks();
            List<Frame> list = frames.get(e.getKey());
            if (list != null) {
                long prev = p.lastTick;
                for (Frame f : List.copyOf(list)) {
                    if (crossed(prev, elapsed, f.tick(), length, p.mode == LoopMode.LOOP)) {
                        try { f.callback().run(); }
                        catch (RuntimeException | LinkageError failure) { runtime.callbackFailed(this, e.getKey(), failure); }
                    }
                }
            }
            p.lastTick = elapsed;
            if (p.mode == LoopMode.ONCE && elapsed >= length && playing.get(e.getKey()) == p) {
                playing.remove(e.getKey());
                runtime.stopped(this, e.getKey());
            }
        }
    }

    static boolean crossed(long prev, long now, int frame, int length, boolean loop) {
        if (!loop) return prev < frame && now >= frame;
        if (now < 0) return false;
        long from = prev + 1, to = now;
        for (long t = Math.max(0, from); t <= to; t++) if (t % length == frame % length) return true;
        return false;
    }
}
