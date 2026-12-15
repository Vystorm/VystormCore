package Vystorm.vystorm_core.schedule.internal;

import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;

/**
 * Picks the {@link Dispatch} for a plugin: Folia's schedulers when the server is Folia (detected once by the class
 * {@code io.papermc.paper.threadedregions.RegionizedServer}), else the Bukkit scheduler of the plugin's server (tests
 * with their own {@code Server}) or the global one. Core-internal; plugins use {@code api.tasks()}.
 */
public final class Dispatchers {
    private static final boolean FOLIA = detect();
    private static volatile Function<Plugin, Dispatch> testFactory;
    private static volatile Boolean testFolia;

    private Dispatchers() {}

    private static boolean detect() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, Dispatchers.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError absent) {
            return false;
        }
    }

    /** True on Folia (region threads, no Bukkit scheduler). */
    public static boolean folia() { Boolean forced = testFolia; return forced != null ? forced : FOLIA; }

    public static Dispatch of(Plugin plugin) {
        Function<Plugin, Dispatch> factory = testFactory;
        if (factory != null) return factory.apply(plugin);
        Server server = plugin == null ? null : plugin.getServer();
        if (folia()) return new FoliaDispatch(plugin, server != null ? server : Bukkit.getServer());
        BukkitScheduler own = server == null ? null : server.getScheduler();
        return new BukkitDispatch(plugin, own != null ? own : Bukkit.getScheduler());
    }

    /** Tests only: replace the factory (fake Folia schedulers); {@code null} restores detection. */
    public static void useForTests(Function<Plugin, Dispatch> factory, Boolean folia) { testFactory = factory;testFolia = folia; }
}
