package Vystorm.vystorm_core.web.internal.sites;

import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.web.WebSite;
import Vystorm.vystorm_core.web.WebSiteOpenEvent;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Clock;

/** Holds Core's {@link SiteStore} and {@link SiteOpener}; set up on enable ({@code plugins/vystorm_core/web/sites.yml}). */
public final class SitesRuntime {
    private static volatile SiteStore store;
    private static volatile SiteOpener opener;
    private static volatile SiteExchangeRoutes exchange;
    private static volatile SiteCommandStore commandStore;
    private static volatile SiteCommandRoutes commands;
    private static volatile Serial serial;

    private SitesRuntime() { }

    public static void enable(Plugin core) {
        SiteStore s = new SiteStore(core.getDataFolder().toPath().resolve("web").resolve("sites.yml"), Clock.systemUTC());
        SiteOpener o = new SiteOpener(s,
                () -> SiteOpener.serverId(core.getConfig().getString("player-handoff.server-id", ""),
                        () -> Vystorm.vystorm_core.CoreApi.network().serverName()),
                Clock.systemUTC(), PostQuantum::available, new SiteOpener.Hooks() {
                    @Override public void fire(WebSiteOpenEvent event) { core.getServer().getPluginManager().callEvent(event); }

                    @Override public void sendLink(Player player, WebSite site, String url) {
                        Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(player, Localization.get().core().component(player, "web.sites.open-link", "name", site.name())
                                .clickEvent(ClickEvent.openUrl(url)));
                    }

                    @Override public void sendFailure(Player player, WebSite site) {
                        Localization.get().core().send(player, "web.sites.open-failed", "name", site.name());
                    }
                }, core.getLogger());
        store = s;
        opener = o;
        exchange = new SiteExchangeRoutes(s, o.issued(),
                new SigningKey(core.getDataFolder().toPath().resolve("web").resolve("site-signing.key"), PostQuantum::available), Clock.systemUTC());
        // 0.90.0: website commands, only templates the admin released (web/site-commands.yml), logged to web/site-commands.log
        java.nio.file.Path web = core.getDataFolder().toPath().resolve("web");
        Vystorm.vystorm_core.schedule.TaskGroup tasks = Vystorm.vystorm_core.schedule.TaskGroup.of(core, "site-commands");
        // 0.91.0: queue writes and log lines go to disk one after another off the server thread
        Serial disk = new Serial(tasks);
        SiteCommandStore cs = new SiteCommandStore(web.resolve("site-commands.yml"), disk);
        SiteCommandRoutes routes = new SiteCommandRoutes(s, cs, Clock.systemUTC(), () -> core.getConfig().getInt("web.sites.commands-per-minute", 30), new SiteCommandRoutes.Hooks() {
            @Override public java.util.Optional<SiteCommandRoutes.Target> player(String player) {
                org.bukkit.OfflinePlayer found;
                try { found = org.bukkit.Bukkit.getOfflinePlayer(java.util.UUID.fromString(player)); }
                catch (IllegalArgumentException name) {
                    found = org.bukkit.Bukkit.getPlayerExact(player);
                    if (found == null) found = Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT.getOfflinePlayerIfCached(player);
                }
                if (found == null || found.getName() == null || !(found.isOnline() || found.hasPlayedBefore())) return java.util.Optional.empty();
                return java.util.Optional.of(new SiteCommandRoutes.Target(found.getUniqueId(), found.getName()));
            }
            @Override public boolean online(java.util.UUID player) { return org.bukkit.Bukkit.getPlayer(player) != null; }
            @Override public void run(String line) { tasks.runGlobal(() -> org.bukkit.Bukkit.dispatchCommand(org.bukkit.Bukkit.getConsoleSender(), line)); }
            @Override public void log(String line) { disk.execute(() -> appendLog(web.resolve("site-commands.log"), line)); }
        });
        core.getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) { routes.joined(event.getPlayer().getUniqueId(), event.getPlayer().getName()); }
        }, core);
        commandStore = cs;
        commands = routes;
        serial = disk;
    }

    /** On disable: writes what is still waiting for the disk, on the calling thread. */
    public static void stop() {
        Serial disk = serial;
        if (disk != null) disk.runAll();
        SiteCommandStore cs = commandStore;
        if (cs != null) cs.flush();
    }

    /** Runs disk work in order, one task at a time, on the plugin's async threads. */
    static final class Serial implements java.util.concurrent.Executor {
        private final Vystorm.vystorm_core.schedule.TaskGroup tasks;
        private final java.util.concurrent.ConcurrentLinkedQueue<Runnable> queue = new java.util.concurrent.ConcurrentLinkedQueue<>();
        private final java.util.concurrent.atomic.AtomicBoolean scheduled = new java.util.concurrent.atomic.AtomicBoolean();

        Serial(Vystorm.vystorm_core.schedule.TaskGroup tasks) { this.tasks = tasks; }

        @Override public void execute(Runnable work) {
            queue.add(work);
            if (scheduled.compareAndSet(false, true)) {
                try { tasks.async(this::drainQueue); }
                catch (RuntimeException disabled) { scheduled.set(false); runAll(); }
            }
        }

        private void drainQueue() {
            runAll();
            scheduled.set(false);
            if (!queue.isEmpty() && scheduled.compareAndSet(false, true)) {
                try { tasks.async(this::drainQueue); }
                catch (RuntimeException disabled) { scheduled.set(false); runAll(); }
            }
        }

        synchronized void runAll() {
            for (Runnable r; (r = queue.poll()) != null; ) {
                try { r.run(); }
                catch (RuntimeException e) { java.util.logging.Logger.getLogger("vystorm_core").warning("Website command disk write failed: " + e); }
            }
        }
    }

    private static synchronized void appendLog(java.nio.file.Path file, String line) {
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.writeString(file, line + System.lineSeparator(), java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (java.io.IOException e) {
            java.util.logging.Logger.getLogger("vystorm_core").warning("Cannot write " + file + ": " + e.getMessage());
        }
    }

    /** The website command routes, or null before Core is enabled. */
    public static SiteCommandRoutes commands() { return commands; }

    /** The website command templates, or null before Core is enabled. */
    public static SiteCommandStore commandStore() { return commandStore; }

    /** The online exchange routes, or null before Core is enabled. */
    public static SiteExchangeRoutes exchange() { return exchange; }

    /** The store, or null before Core is enabled (tests, other plugins' unit tests). */
    public static SiteStore store() { return store; }

    /** The opener, or null before Core is enabled. */
    public static SiteOpener opener() { return opener; }
}
