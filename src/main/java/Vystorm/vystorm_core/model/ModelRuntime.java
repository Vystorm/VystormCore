package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core.item.look.Looks;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.joml.Vector3f;

/**
 * Runs the models: every tick it advances animations and callbacks, plays the automatic states and, by distance of
 * the nearest viewer, samples the poses and hands the changed bones to the renderer (near: every 2 ticks, far: every
 * 6, beyond the view distance: nothing). Server thread only.
 *
 * @since 0.75.0
 */
public final class ModelRuntime {
    /** What the runtime needs from the server (a stand-in in tests). */
    public interface Host {
        float bodyYaw(LivingEntity hitbox);

        /** Blocks per tick. */
        double horizontalSpeed(LivingEntity hitbox);

        /** Blocks to the nearest player in the world, {@link Double#MAX_VALUE} without one. */
        double nearestViewer(LivingEntity hitbox);

        /** View distance in blocks. */
        double viewDistance(LivingEntity hitbox);

        boolean valid(LivingEntity hitbox);

        /** Players that may see the hitbox, with whether Core's pack works for them (null: not checked here). */
        default Map<Player, ModelVisibility> viewers(LivingEntity hitbox) { return Map.of(); }
    }

    static final int NEAR = 24;
    static final int INTERPOLATION = 3;
    static final float WALK_SPEED = 0.03f;
    static final int MAX_DEATH_TICKS = 60;
    static final int FLASH_TICKS = 5;
    static final int VIEWER_CHECK = 20;

    /** Shows nothing and samples no poses: servers before 1.21.4, where every player sees the vanilla mob. */
    private static final ModelRenderer HIDDEN = new ModelRenderer() {
        @Override public void spawn(ModelInstance instance) {}
        @Override public void update(ModelInstance instance, Map<String, BonePose> changed, int interpolationTicks) {}
        @Override public void remove(ModelInstance instance) {}
        @Override public void viewerChanged(ModelInstance instance, Player viewer, boolean hasPack) {}
        @Override public boolean wantsPoses() { return false; }
    };

    private volatile ModelRenderer renderer;
    private final Host host;
    private final boolean shows;
    // Folia (0.88.0): mobs get and lose models on many region threads
    private final Map<UUID, ModelInstance> instances = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile long tick;
    /** Folia: runs one model's tick on the thread that owns its mob; null: every model ticks in {@link #tick()}. */
    private volatile MobTasks onMobThread;

    /** Runs {@code work} on the thread that owns the mob, or {@code retired} when the mob is gone first. */
    @FunctionalInterface
    public interface MobTasks { void run(LivingEntity mob, Runnable work, Runnable retired); }

    public void mobThreads(MobTasks handOver) { this.onMobThread = handOver; }
    private BiConsumer<String, Throwable> log = (m, e) -> {};
    private java.util.function.Consumer<ModelInstance> detachedHook = i -> {};

    /** A runtime for Minecraft 1.21.4 and newer. */
    public ModelRuntime(ModelRenderer renderer, Host host) { this(renderer, host, Looks.Mode.ITEM_MODEL); }

    /**
     * A runtime for a server mode. Before 1.21.4 ({@link Looks.Mode#LEGACY}) no renderer is ever called: no bones, no
     * hit boxes, the mob stays the visible vanilla mob for everyone; animations, automatic states and
     * {@link ModelHandle#onFrame} callbacks still run, so plugin fight logic keeps its timing.
     */
    public ModelRuntime(ModelRenderer renderer, Host host, Looks.Mode mode) {
        this.shows = mode == Looks.Mode.ITEM_MODEL;
        this.renderer = shows ? renderer : HIDDEN;
        this.host = host;
    }

    public void log(BiConsumer<String, Throwable> log) { this.log = log; }

    /** False before 1.21.4: models only run their animations and callbacks, nothing is shown. */
    public boolean showsModels() { return shows; }

    public ModelRenderer renderer() { return renderer; }

    /** Swaps the backend: every model is removed from the old one and shown by the new one (ignored before 1.21.4). */
    public void renderer(ModelRenderer next) {
        if (!shows) return;
        for (ModelInstance instance : instances.values()) safely(() -> renderer.remove(instance));
        renderer = next;
        for (ModelInstance instance : instances.values()) {
            instance.sent.clear();
            instance.rendererState(null);
            safely(() -> next.spawn(instance));
        }
    }

    public long currentTick() { return tick; }

    /** Ticks between updates at that distance: 2 near (up to 24 blocks), 6 farther, 0 = none beyond the view distance. */
    public static int interval(double distance, double viewDistance) {
        if (distance > viewDistance) return 0;
        return distance <= NEAR ? 2 : 6;
    }

    public void add(ModelInstance instance) {
        ModelInstance previous = instances.put(instance.hitbox().getUniqueId(), instance);
        if (previous != null && previous != instance) { previous.removed = true; safely(() -> renderer.remove(previous)); }
        safely(() -> renderer.spawn(instance));
    }

    public ModelInstance of(UUID hitbox) { return instances.get(hitbox); }

    public List<ModelInstance> instances() { return List.copyOf(instances.values()); }

    public void remove(ModelInstance instance) {
        if (instance.removed) return;
        instance.removed = true;
        instances.remove(instance.hitbox().getUniqueId(), instance);
        safely(() -> renderer.remove(instance));
    }

    /** Called after a model was removed on purpose ({@link ModelHandle#remove()}), not on unload or death. */
    public void detached(java.util.function.Consumer<ModelInstance> hook) { this.detachedHook = hook == null ? i -> {} : hook; }

    /** Removes a model on purpose: like {@link #remove} plus the detach hook (tags off the mob). */
    public void detach(ModelInstance instance) {
        if (instance.removed) return;
        remove(instance);
        try { detachedHook.accept(instance); }
        catch (RuntimeException | LinkageError failure) { log.accept("Model clean-up failed", failure); }
    }

    /** Removes every model (Core disable). */
    public void clear() { for (ModelInstance instance : instances()) remove(instance); }

    public void tick() {
        tick++;
        MobTasks own = onMobThread;
        for (ModelInstance instance : instances()) {
            if (own != null) {
                // Folia: this timer runs on the global region thread; the mob and its bones belong to its region
                if (instance.tickQueued) continue;
                instance.tickQueued = true;
                own.run(instance.hitbox(), () -> {
                    instance.tickQueued = false;
                    if (!instance.removed && instances.get(instance.hitbox().getUniqueId()) == instance) tickSafely(instance);
                }, () -> {   // the mob is gone: the model goes too
                    instance.tickQueued = false;
                    if (!instance.removed) remove(instance);
                });
                continue;
            }
            tickSafely(instance);
        }
    }

    private void tickSafely(ModelInstance instance) {
        try { tick(instance); }
        catch (RuntimeException | LinkageError failure) {
            log.accept("Model " + instance.modelId() + " failed and was removed", failure);
            remove(instance);
        }
    }

    private void tick(ModelInstance instance) {
        LivingEntity hitbox = instance.hitbox();
        if (instance.dying) {
            if (tick >= instance.removeAt) { remove(instance); return; }
        } else if (!host.valid(hitbox)) {
            remove(instance);
            return;
        }
        instance.advance(tick);
        if (instance.removed) return;
        if (instance.flashUntil >= 0 && tick >= instance.flashUntil) {
            instance.flashUntil = -1;
            safely(() -> renderer.flash(instance, false));
        }
        if (instance.options().autoStates() && !instance.dying) autoState(instance, hitbox);
        if (shows && tick % VIEWER_CHECK == 0) viewers(instance);
        ModelRenderer current = renderer;
        if (!current.wantsPoses(instance)) return;
        int every = interval(host.nearestViewer(hitbox), host.viewDistance(hitbox));
        if (every == 0 || tick - instance.lastUpdate < every) return;
        instance.lastUpdate = tick;
        Map<String, BonePose> poses = AnimationSampler.sample(instance.model(), instance.active(tick), host.bodyYaw(hitbox));
        float scale = instance.options().scale();
        Map<String, BonePose> changed = new LinkedHashMap<>();
        for (Map.Entry<String, BonePose> e : poses.entrySet()) {
            BonePose pose = scale == 1f ? e.getValue()
                    : new BonePose(new Vector3f(e.getValue().translation()).mul(scale), e.getValue().rotation(), new Vector3f(e.getValue().scale()).mul(scale));
            if (AnimationSampler.changed(instance.sent.get(e.getKey()), pose)) changed.put(e.getKey(), pose);
        }
        if (changed.isEmpty()) return;
        instance.sent.putAll(changed);
        current.update(instance, changed, Math.max(INTERPOLATION, every));
    }

    private void autoState(ModelInstance instance, LivingEntity hitbox) {
        boolean moving = host.horizontalSpeed(hitbox) > WALK_SPEED;
        String want = moving ? "walk" : "idle", other = moving ? "idle" : "walk";
        Map<String, BbAnimation> anims = instance.model().source().animations();
        if (instance.playing(other)) instance.stop(other);
        if (anims.containsKey(want) && !instance.playing(want)) instance.play(want, new PlayOptions(LoopMode.LOOP, 1f, 4));
    }

    private void viewers(ModelInstance instance) {
        for (Map.Entry<Player, ModelVisibility> e : host.viewers(instance.hitbox()).entrySet()) {
            Player player = e.getKey();
            boolean vanilla = e.getValue() == ModelVisibility.VANILLA_HITBOX;
            boolean known = instance.vanillaViewers().contains(player.getUniqueId());
            if (vanilla) instance.vanillaViewers().add(player.getUniqueId());
            else instance.vanillaViewers().remove(player.getUniqueId());
            // vanilla viewers are told again every check: the server resends the mob's own (invisible) flags at times
            if (vanilla || known) safely(() -> renderer.viewerChanged(instance, player, !vanilla));
        }
    }

    /** The mob died: plays {@code death} (at most 3 s), then removes the model. */
    public void death(ModelInstance instance) {
        if (instance.dying || instance.removed) return;
        BbAnimation death = instance.model().source().animations().get("death");
        if (death == null) { remove(instance); return; }
        for (String name : new ArrayList<>(instance.playing.keySet())) instance.stop(name);
        instance.play("death", new PlayOptions(LoopMode.HOLD, 1f, 0));
        instance.dying = true;
        instance.removeAt = tick + Math.min(MAX_DEATH_TICKS, Math.max(1, Math.round(death.lengthSeconds() * 20f)));
    }

    /** The mob was hurt: short flash and {@code hurt}. */
    public void hurt(ModelInstance instance) {
        if (instance.dying || instance.removed) return;
        if (instance.flashUntil < 0) safely(() -> renderer.flash(instance, true));
        instance.flashUntil = tick + FLASH_TICKS;
        if (instance.options().autoStates() && instance.model().source().animations().containsKey("hurt")) instance.play("hurt", new PlayOptions(LoopMode.ONCE, 1f, 1));
    }

    /** The mob hit something in melee: {@code attack}. */
    public void meleeAttack(ModelInstance instance) {
        if (instance.dying || instance.removed || !instance.options().autoStates()) return;
        if (instance.model().source().animations().containsKey("attack")) instance.play("attack", new PlayOptions(LoopMode.ONCE, 1f, 2));
    }

    void started(ModelInstance instance, String animation, PlayOptions options) { safely(() -> renderer.animationStarted(instance, animation, options)); }

    void stopped(ModelInstance instance, String animation) { safely(() -> renderer.animationStopped(instance, animation)); }

    void boneVisible(ModelInstance instance, String bone, boolean visible) { safely(() -> renderer.boneVisible(instance, bone, visible)); }

    void callbackFailed(ModelInstance instance, String animation, Throwable failure) {
        log.accept("Frame callback of " + instance.modelId() + " / " + animation + " failed", failure);
    }

    private void safely(Runnable action) {
        try { action.run(); }
        catch (RuntimeException | LinkageError failure) { log.accept("Model renderer failed", failure); }
    }
}
