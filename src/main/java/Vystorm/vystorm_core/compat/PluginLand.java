package Vystorm.vystorm_core.compat;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Land of plugin generators on Paper 26.4. Minecraft 26.4 builds noise, surface and carvers in one step, and Paper
 * (seen up to build 64) leaves a world's plugin generator out of it whenever the server's normal noise generator stands
 * right behind it: the world silently gets vanilla land. With any other generator behind it, Paper takes the correct
 * way. So a second, empty plugin generator is put in between, which hands everything on to the server's own one.
 *
 * <p>Only worlds whose generator comes from Core or a plugin that depends on Core are touched, and only on servers with
 * that gap. Land that already exists stays as it is. @since 0.85.4
 */
public final class PluginLand implements Listener {
    private static final String CUSTOM = "org.bukkit.craftbukkit.generator.CustomChunkGenerator";
    private static final String NOISE = "net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator";

    /** Adds nothing of its own and lets the server do everything. */
    static final class Untouched extends ChunkGenerator {
        @Override public boolean shouldGenerateNoise() { return true; }
        @Override public boolean shouldGenerateSurface() { return true; }
        @Override public boolean shouldGenerateCaves() { return true; }
        @Override public boolean shouldGenerateDecorations() { return true; }
        @Override public boolean shouldGenerateMobs() { return true; }
        @Override public boolean shouldGenerateStructures() { return true; }
    }

    /** The server classes needed, looked up once. */
    private record Server(Class<?> custom, Class<?> noise, Field delegate, Constructor<?> create) {
        static Server find() throws ReflectiveOperationException {
            Class<?> custom = Class.forName(CUSTOM), noise = Class.forName(NOISE);
            Field delegate = custom.getDeclaredField("delegate");
            delegate.setAccessible(true);
            Constructor<?> create = Arrays.stream(custom.getConstructors())
                    .filter(c -> c.getParameterCount() == 3 && c.getParameterTypes()[2] == ChunkGenerator.class)
                    .findFirst().orElseThrow(() -> new NoSuchMethodException(CUSTOM));
            return new Server(custom, noise, delegate, create);
        }
    }

    private static volatile boolean gap;
    private static volatile Server server;
    private static volatile BooleanSupplier enabled = () -> false;

    private final Plugin core;

    private PluginLand(Plugin core) { this.core = core; }

    /** Before any world exists (Core loads at STARTUP). {@code on} is asked for every world that loads. */
    public static void start(Plugin core, BooleanSupplier on) {
        enabled = on;
        gap = gap();
        if (!gap) return;
        try { server = Server.find(); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError other) {
            core.getLogger().log(Level.WARNING, "This server ignores the world generators of plugins, and Vystorm Core cannot correct that here. New chunks in such worlds get vanilla land.", other);
            return;
        }
        core.getServer().getPluginManager().registerEvents(new PluginLand(core), core);
    }

    /** Whether the land of plugin generators is really built here: by the server itself or with this correction. */
    public static boolean works() { return !gap || server != null && enabled.getAsBoolean(); }

    /** Whether this server has the gap: one terrain step, and a noise generator that never asks the plugin about it. */
    private static boolean gap() {
        try {
            Class<?> custom = Class.forName(CUSTOM), noise = Class.forName(NOISE);
            if (Arrays.stream(custom.getDeclaredMethods()).noneMatch(m -> m.getName().equals("buildTerrain"))) return false;
            try (InputStream in = noise.getResourceAsStream("NoiseBasedChunkGenerator.class")) {
                return in != null && skips(in.readAllBytes());
            }
        } catch (java.io.IOException | ReflectiveOperationException | LinkageError other) { return false; }
    }

    /** The noise generator knows of plugin generators, but does not ask them whether the server may build the land. */
    static boolean skips(byte[] noiseClass) {
        String text = new String(noiseClass, StandardCharsets.ISO_8859_1);
        return text.contains("CustomChunkGenerator") && !text.contains("shouldGenerateNoise");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInit(WorldInitEvent event) {
        World world = event.getWorld();
        ChunkGenerator generator = world.getGenerator();
        if (generator == null || !enabled.getAsBoolean() || !ours(generator)) return;
        try {
            if (correct(world)) core.getLogger().info("World " + world.getName() + ": this Paper version would ignore its generator and build vanilla land; Vystorm Core corrected that.");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            core.getLogger().log(Level.SEVERE, "World " + world.getName() + ": new chunks may get vanilla land instead of the land of its generator", failure);
        }
    }

    private boolean ours(ChunkGenerator generator) {
        try {
            Plugin owner = JavaPlugin.getProvidingPlugin(generator.getClass());
            String name = core.getName();
            return owner.getName().equals(name) || owner.getDescription().getDepend().contains(name) || owner.getDescription().getSoftDepend().contains(name);
        } catch (IllegalArgumentException | IllegalStateException serverClass) { return false; }
    }

    private static boolean correct(World world) throws ReflectiveOperationException {
        Server s = server;
        Object level = call(world, "getHandle"), used = call(call(level, "getChunkSource"), "getGenerator");
        if (!s.custom().isInstance(used)) return false;
        Object behind = s.delegate().get(used);
        if (!s.noise().isInstance(behind)) return false;
        s.delegate().set(used, s.create().newInstance(level, behind, new Untouched()));
        return true;
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        for (var method : target.getClass().getMethods())
            if (method.getName().equals(name) && method.getParameterCount() == 0 && !method.isBridge()) return method.invoke(target);
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }
}
