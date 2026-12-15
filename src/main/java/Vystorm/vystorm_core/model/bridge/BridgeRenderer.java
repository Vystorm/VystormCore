package Vystorm.vystorm_core.model.bridge;

import Vystorm.vystorm_core.model.BonePose;
import Vystorm.vystorm_core.model.ModelInstance;
import Vystorm.vystorm_core.model.ModelLibrary;
import Vystorm.vystorm_core.model.ModelRenderer;
import Vystorm.vystorm_core.model.PlayOptions;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Hands Core's models to another model plugin by reflection (no compile dependency): the original {@code .bbmodel} is
 * copied into that plugin's model folder, animations are forwarded by name. Anything that does not fit the installed
 * version logs one warning and the model is shown by Core's own renderer instead. Server thread only.
 *
 * @since 0.75.0
 */
public abstract class BridgeRenderer implements ModelRenderer {
    /** The bridged model of one mob. */
    protected record Bridged(Object handle, Object animator) {}

    private final ModelRenderer own;
    private final ModelLibrary library;
    private final BiConsumer<String, Throwable> log;
    // Folia: models spawn on many region threads at once
    private final Set<String> installed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean broken, warned;

    protected BridgeRenderer(ModelRenderer own, ModelLibrary library, BiConsumer<String, Throwable> log) {
        this.own = own;
        this.library = library;
        this.log = log;
    }

    /** The bridge plugin's name ({@code ModelEngine}, {@code BetterModel}). */
    protected abstract String plugin();

    /** Folder inside the bridge plugin's data folder that receives the files. */
    protected abstract String folder();

    /** Console command that makes the bridge plugin read new files. */
    protected abstract String reloadCommand();

    /** Creates the bridged model on the mob. */
    protected abstract Bridged create(ModelInstance instance, String bridgeId) throws ReflectiveOperationException;

    protected abstract void play(Bridged bridged, String animation, PlayOptions options) throws ReflectiveOperationException;

    protected abstract void stop(Bridged bridged, String animation) throws ReflectiveOperationException;

    protected abstract void destroy(Bridged bridged) throws ReflectiveOperationException;

    /** The model's name in the bridge plugin: {@code <namespace>__<id>}. */
    public static String bridgeId(String modelId) { return modelId.replace(":", "__").replace('/', '_'); }

    /** Copies every loaded model into the bridge plugin's folder and lets it reload once. */
    public void installAll() {
        boolean any = false;
        for (String id : library.ids()) any |= install(id);
        if (any) reload();
    }

    private boolean install(String id) {
        if (installed.contains(id)) return false;
        Plugin target = Bukkit.getPluginManager().getPlugin(plugin());
        var entry = library.get(id);
        if (target == null || entry.isEmpty()) return false;
        File file = new File(new File(target.getDataFolder(), folder()), bridgeId(id) + ".bbmodel");
        try {
            Files.createDirectories(file.getParentFile().toPath());
            byte[] bytes = entry.get().source();
            boolean same = file.isFile() && Arrays.equals(Files.readAllBytes(file.toPath()), bytes);
            if (!same) Files.write(file.toPath(), bytes);
            installed.add(id);
            return !same;
        } catch (IOException failed) {
            warn("could not write " + file.getName(), failed);
            return false;
        }
    }

    private void reload() {
        // Folia: console commands only run on the global region thread; models spawn on region threads
        Plugin core = Vystorm.vystorm_core.CoreApi.plugin();
        Runnable run = () -> {
            try { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), reloadCommand()); }
            catch (RuntimeException | LinkageError failed) { warn("reload command failed", failed); }
        };
        if (core == null || !core.isEnabled()) run.run();
        else Vystorm.vystorm_core.schedule.TaskGroup.of(core, "model-bridge").runGlobal(run);
    }

    @Override public void spawn(ModelInstance instance) {
        if (!broken) {
            if (install(instance.modelId())) {
                // a model the bridge plugin has not read yet: this mob is shown by Core, later ones by the bridge
                reload();
            } else {
                try {
                    instance.rendererState(create(instance, bridgeId(instance.modelId())));
                    return;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
                    broken = true;
                    warn("does not fit this version of " + plugin(), failed);
                }
            }
        }
        own.spawn(instance);
    }

    private static Bridged bridged(ModelInstance instance) { return instance.rendererState() instanceof Bridged b ? b : null; }

    @Override public boolean wantsPoses(ModelInstance instance) { return bridged(instance) == null; }

    @Override public boolean wantsPoses() { return true; }

    @Override public void update(ModelInstance instance, Map<String, BonePose> changed, int interpolationTicks) {
        if (bridged(instance) == null) own.update(instance, changed, interpolationTicks);
    }

    @Override public void remove(ModelInstance instance) {
        Bridged b = bridged(instance);
        if (b == null) { own.remove(instance); return; }
        instance.rendererState(null);
        try { destroy(b); } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) { warn("could not remove a model", failed); }
    }

    @Override public void viewerChanged(ModelInstance instance, Player viewer, boolean hasPack) {
        if (bridged(instance) == null) own.viewerChanged(instance, viewer, hasPack);
    }

    @Override public void boneVisible(ModelInstance instance, String bone, boolean visible) {
        if (bridged(instance) == null) own.boneVisible(instance, bone, visible);
    }

    @Override public void flash(ModelInstance instance, boolean on) {
        if (bridged(instance) == null) own.flash(instance, on);
    }

    @Override public void animationStarted(ModelInstance instance, String animation, PlayOptions options) {
        Bridged b = bridged(instance);
        if (b == null) return;
        try { play(b, animation, options); } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) { warn("could not play " + animation, failed); }
    }

    @Override public void animationStopped(ModelInstance instance, String animation) {
        Bridged b = bridged(instance);
        if (b == null) return;
        try { stop(b, animation); } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) { warn("could not stop " + animation, failed); }
    }

    private void warn(String what, Throwable failure) {
        if (warned) return;
        warned = true;
        log.accept("Model bridge to " + plugin() + ": " + what + "; Core shows its own models where needed", failure);
    }

    /** Calls the public method {@code name} with {@code args.length} parameters that accepts the arguments. */
    protected static Object call(Object target, String name, Object... args) throws ReflectiveOperationException {
        Class<?> type = target instanceof Class<?> c ? c : target.getClass();
        Object receiver = target instanceof Class<?> ? null : target;
        for (Method m : type.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            if (receiver == null && !Modifier.isStatic(m.getModifiers())) continue;
            if (!accepts(m.getParameterTypes(), args)) continue;
            m.setAccessible(true);
            return m.invoke(receiver, args);
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "/" + args.length);
    }

    private static boolean accepts(Class<?>[] types, Object[] args) {
        for (int i = 0; i < types.length; i++) {
            if (args[i] == null) { if (types[i].isPrimitive()) return false; continue; }
            Class<?> t = types[i].isPrimitive() ? boxed(types[i]) : types[i];
            if (!t.isInstance(args[i])) return false;
        }
        return true;
    }

    private static Class<?> boxed(Class<?> p) {
        if (p == boolean.class) return Boolean.class;
        if (p == double.class) return Double.class;
        if (p == float.class) return Float.class;
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        return Object.class;
    }

    /** Unwraps an {@link java.util.Optional} result. */
    protected static Object unwrap(Object value) throws NoSuchMethodException {
        if (value instanceof java.util.Optional<?> o) {
            if (o.isEmpty()) throw new NoSuchMethodException("empty result");
            return o.get();
        }
        if (value == null) throw new NoSuchMethodException("null result");
        return value;
    }
}
