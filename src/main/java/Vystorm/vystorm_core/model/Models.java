package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core.compat.ServerCompat;
import Vystorm.vystorm_core.item.look.Looks;
import Vystorm.vystorm_core.model.internal.BukkitModelHost;
import Vystorm.vystorm_core.pack.internal.ContentAssets;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Blockbench models on mobs ({@code api.mobs().models()}). A plugin loads its {@code .bbmodel} files once and puts a
 * model on any living entity; the entity stays the real mob (pathing, damage, AI) and becomes invisible, the model's
 * bones ride on it and play its animations.
 *
 * <pre>{@code
 * try (Reader in = new InputStreamReader(getResource("models/herald.bbmodel"), UTF_8)) { core.mobs().models().load(this, "bloodmoon:herald", in); }
 * core.mobs().models().loadFolder(this, new File(getDataFolder(), "models"));   // server owners' own models
 * ModelHandle herald = core.mobs().models().apply(ravager, "bloodmoon:herald", ModelOptions.DEFAULTS).orElse(null);
 * herald.onFrame("attack_cleave", 20, () -> hitCone());
 * herald.play("attack_cleave", PlayOptions.once());
 * }</pre>
 *
 * <p>Automatic states by name: {@code idle}, {@code walk}, {@code attack}, {@code hurt}, {@code death} (missing ones
 * are skipped; {@code death} plays before the bones go). Bones named {@code hit_*} become interaction boxes that pass
 * hits on to the mob; the bone {@code hitbox} only sizes the mob ({@link ModelOptions#scaleHitbox()}); bones whose name
 * contains {@code core} or {@code glow} are shown at full brightness. Models face north (-Z) in Blockbench.
 * Players without Core's pack see the vanilla mob. Before Minecraft 1.21.4 every player is such a player: no bones and
 * no hit boxes are spawned, the mob stays visible, but animations, automatic states and {@code onFrame} callbacks still
 * run (fight logic keeps its timing); no backend bridge is used there. Server thread only (loading may run on any thread).
 *
 * @since 0.75.0
 */
public final class Models {
    /** Data key on the mob: the model id. */
    public static final NamespacedKey MODEL = new NamespacedKey("vystorm_core", "model");
    /** Data key on the mob: the options, to rebuild after a chunk load. */
    public static final NamespacedKey OPTIONS = new NamespacedKey("vystorm_core", "model_options");

    private static volatile ModelLibrary library;
    private static volatile ModelRuntime runtime;
    private static volatile BukkitTask task;
    private static volatile Plugin core;
    private static volatile ModelRenderer own;
    private static volatile ModelBackend backend = ModelBackend.OWN;

    private Models() {}

    static ModelLibrary library() {
        ModelLibrary current = library;
        if (current != null) return current;
        synchronized (Models.class) {
            if (library == null) {
                library = new ModelLibrary(ContentAssets.shared());
                library.log(Models::log);
            }
            return library;
        }
    }

    /** The running runtime, or null before Core enabled it. */
    public static ModelRuntime runtime() { return runtime; }

    /**
     * Loads or replaces a model from Blockbench JSON. The id's namespace must be the plugin's name in lower case.
     *
     * @throws IllegalArgumentException for a foreign namespace or a broken file
     * @throws UncheckedIOException when the reader fails
     */
    public static void load(Plugin owner, String id, Reader bbmodel) {
        try { library().load(owner, id, bbmodel); }
        catch (IOException failed) { throw new UncheckedIOException(failed); }
    }

    /** Loads every {@code *.bbmodel} of a folder as {@code <plugin>:<file name>}; broken files are logged and skipped. */
    public static int loadFolder(Plugin owner, File folder) { return library().loadFolder(owner, folder); }

    /**
     * Puts a model on a mob (replacing one it had). Empty when the model is unknown or Core's model runtime is not
     * running. Server thread.
     */
    public static Optional<ModelHandle> apply(LivingEntity hitbox, String id, ModelOptions options) {
        ModelRuntime running = runtime;
        if (running == null || hitbox == null) return Optional.empty();
        Optional<ModelLibrary.Entry> entry = library().get(id);
        if (entry.isEmpty()) return Optional.empty();
        ModelOptions opts = options == null ? ModelOptions.DEFAULTS : options;
        BakedModel model = entry.get().model();
        hitbox.getPersistentDataContainer().set(MODEL, PersistentDataType.STRING, model.id());
        hitbox.getPersistentDataContainer().set(OPTIONS, PersistentDataType.STRING, opts.encode());
        // before 1.21.4 nothing is shown, so the mob stays visible for everyone
        if (opts.hideHitbox() && running.showsModels()) hitbox.setInvisible(true);
        if (opts.scaleHitbox()) scaleHitbox(hitbox, model.source().hitboxHeight() * opts.scale());
        ModelInstance instance = new ModelInstance(model, hitbox, opts, running);
        running.add(instance);
        return Optional.of(instance);
    }

    /** The model on an entity (the mob or one of its bones). */
    public static Optional<ModelHandle> of(Entity entity) {
        ModelRuntime running = runtime;
        if (running == null || entity == null) return Optional.empty();
        ModelInstance direct = running.of(entity.getUniqueId());
        if (direct != null) return Optional.of(direct);
        java.util.UUID owner = EntityModelRenderer.owner(entity);
        return owner == null ? Optional.empty() : Optional.ofNullable(running.of(owner));
    }

    /** All loaded model ids. */
    public static Set<String> ids() { return library().ids(); }

    /** The baked model of an id. */
    public static Optional<BakedModel> model(String id) { return library().get(id).map(ModelLibrary.Entry::model); }

    /** Removes the models of a plugin and every running copy of them (Core does this when the plugin is disabled). */
    public static void unregisterAll(Plugin owner) {
        ModelLibrary current = library;
        if (current == null) return;
        Set<String> ids = current.unregisterAll(owner);
        ModelRuntime running = runtime;
        if (running != null) for (ModelInstance instance : running.instances()) if (ids.contains(instance.modelId())) detach(instance);
    }

    /** Core lifecycle: starts the runtime with the given renderer (null: Core's display-entity renderer). */
    public static synchronized void start(Plugin plugin, ModelRenderer renderer) {
        if (runtime != null) return;
        core = plugin;
        Looks.Mode mode = Looks.mode();
        if (renderer == null) {
            EntityModelRenderer own = new EntityModelRenderer(plugin);
            own.log(Models::log);
            renderer = own;
        }
        own = renderer;
        backend = ModelBackend.OWN;
        ModelRuntime created = new ModelRuntime(renderer, new BukkitModelHost(), mode);
        created.log(Models::log);
        created.detached(Models::cleanUp);
        runtime = created;
        Vystorm.vystorm_core.schedule.TaskGroup tasks = Vystorm.vystorm_core.schedule.TaskGroup.of(plugin, "models");
        // 0.88.0 Folia: each model ticks on the thread that owns its mob
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) created.mobThreads((mob, work, retired) -> {
            if (tasks.entityLater(mob, -1, work, retired) != null) return;
            try { retired.run(); } catch (RuntimeException | LinkageError offRegion) { /* its bones went with its chunk */ }
        });
        task = tasks.timer(1L, 1L, created::tick);
        ModelListener.register(plugin, created);
    }

    /**
     * Core lifecycle: picks the backend from {@code models.backend} ({@code auto}, {@code own}, {@code modelengine},
     * {@code bettermodel}) at enable and on a config reload; running models move to the new backend.
     */
    public static synchronized void useBackend(String configured) {
        ModelRuntime running = runtime;
        if (running == null || !running.showsModels()) return;
        var plugins = Bukkit.getPluginManager();
        boolean me = plugins.isPluginEnabled("ModelEngine"), bm = plugins.isPluginEnabled("BetterModel");
        ModelBackend want = ModelBackend.choose(ModelBackend.parse(configured), me, bm);
        if (want == backend) return;
        ModelRenderer next = switch (want) {
            case MODELENGINE -> new Vystorm.vystorm_core.model.bridge.ModelEngineRenderer(own, library(), Models::log);
            case BETTERMODEL -> new Vystorm.vystorm_core.model.bridge.BetterModelRenderer(own, library(), Models::log);
            default -> own;
        };
        if (next instanceof Vystorm.vystorm_core.model.bridge.BridgeRenderer bridge) bridge.installAll();
        backend = want;
        running.renderer(next);
    }

    /** The backend that shows the models now. */
    public static ModelBackend backend() { return backend; }

    /** Core lifecycle: removes every shown model (the mobs keep their tags and get the model again on the next start). */
    public static synchronized void shutdown() {
        BukkitTask t = task;
        if (t != null) t.cancel();
        task = null;
        ModelRuntime running = runtime;
        runtime = null;
        if (running != null) running.clear();
    }

    /** Puts the model back on a tagged mob (after a chunk load); false when the model is not loaded. */
    static boolean rebuild(LivingEntity hitbox) {
        String id = hitbox.getPersistentDataContainer().get(MODEL, PersistentDataType.STRING);
        if (id == null || library().get(id).isEmpty()) return false;
        return apply(hitbox, id, ModelOptions.decode(hitbox.getPersistentDataContainer().get(OPTIONS, PersistentDataType.STRING))).isPresent();
    }

    /** Removes a model on purpose: the mob loses the tags and is visible again. */
    static void detach(ModelInstance instance) {
        ModelRuntime running = runtime;
        if (running != null) running.detach(instance);
    }

    private static void cleanUp(ModelInstance instance) {
        LivingEntity hitbox = instance.hitbox();
        try {
            hitbox.getPersistentDataContainer().remove(MODEL);
            hitbox.getPersistentDataContainer().remove(OPTIONS);
            if (instance.options().hideHitbox()) hitbox.setInvisible(false);
        } catch (RuntimeException | LinkageError gone) {
            // the mob is already gone
        }
    }

    private static void scaleHitbox(LivingEntity hitbox, float height) {
        try {
            Attribute scale = ServerCompat.attribute("SCALE", "GENERIC_SCALE");
            if (scale == null) return;
            AttributeInstance attribute = hitbox.getAttribute(scale);
            if (attribute == null) return;
            double current = attribute.getBaseValue();
            double natural = hitbox.getHeight() / Math.max(0.01, current);
            if (natural > 0) attribute.setBaseValue(Math.max(0.0625, Math.min(16, height / natural)));
        } catch (RuntimeException | LinkageError older) {
            // no scale attribute before 1.20.5: the mob keeps its size
        }
    }

    static void log(String message, Throwable failure) {
        try { Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages.high("[Models] " + message, failure); }
        catch (RuntimeException | LinkageError noLog) { /* tests without a server */ }
    }
}
