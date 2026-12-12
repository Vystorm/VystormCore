package Vystorm.vystorm_core.pack;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import Vystorm.vystorm_core.main;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;

/**
 * Zentraler Resource-Pack-Manager (Items §20, ADR-002): Plugins registrieren Assets über {@link #assets()}, Core baut
 * daraus ein versioniertes Pack (SHA-1), veröffentlicht es (eingebauter HTTP-Server oder externe URL), sendet es beim
 * Join und verfolgt den {@link PackState} je Spieler. Konfiguration: {@code plugins/vystorm_core/resource-pack.yml}.
 *
 * <p>Modus {@code public-url}: Core baut das Pack weiterhin lokal nach {@code plugins/vystorm_core/resource-pack/vystorm-pack.zip}
 * und sendet dessen SHA-1. Die Datei muss nach jeder Asset-Änderung manuell unter der externen URL hochgeladen werden,
 * sonst lehnen Clients das Pack wegen Hash-Abweichung ab (FAILED). Ohne externe Infrastruktur den eingebauten
 * HTTP-Server mit {@code http.public-host} verwenden.
 *
 * <p>Thread-Vertrag: {@link #register}, {@link #ensurePack} und {@link #state} vom Server-Thread aufrufen; der Aufbau
 * läuft auf einem virtuellen Thread, veröffentlicht wird wieder auf dem Server-Thread.
 * <p>Preferred access: {@code api.ressource().packs()}.
 */
public final class ResourcePacks {
    public record Settings(boolean enabled, boolean sendOnJoin, boolean required, String prompt, int packFormat, String publicUrl,
                           boolean httpEnabled, String bind, int port, String publicHost) {}

    /** Veröffentlichter Stand: ZIP, Hash und Registry-Revision werden gemeinsam und atomar getauscht. */
    record Published(byte[] zip, String sha1, long revision) {}

    static final int DEFAULT_PORT = 8165;
    static final int DEFAULT_PACK_FORMAT = 88;

    private static final AssetRegistry ASSETS = new AssetRegistry();
    private static final Map<UUID, PackState> STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, String> SENT_HASH = new ConcurrentHashMap<>();
    private static final Map<UUID, CompletableFuture<PackState>> WAITING = new ConcurrentHashMap<>();
    private static final AtomicBoolean LIFECYCLE = new AtomicBoolean();
    private static final AtomicBoolean REBUILD_QUEUED = new AtomicBoolean();
    /** The built-in HTTP server starts with the first pack module, not at boot (no open port while nothing is served). */
    private static final AtomicBoolean HTTP_TRIED = new AtomicBoolean();
    /** Earlier default prompts; they (and an empty prompt) are shown in the player's language ({@code pack.prompt}). */
    static final java.util.Set<String> DEFAULT_PROMPTS = java.util.Set.of("",
            "Vystorm benötigt sein Resource-Pack für eigene Items und Oberflächen.",
            "Vystorm needs its resource pack for custom items and interfaces.");
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("vystorm-core-pack".getBytes());
    /** How often Core puts its pack back per player session after someone else removed it (0.73.1). */
    static final int MAX_READDS = 2;
    /** Ticks between a noticed removal and Core's re-add, so the other plugin's push lands first and Core's sits on top. */
    static final long READD_DELAY_TICKS = 20L;
    /** Removals by others noticed per player in this session. */
    private static final Map<UUID, Integer> REMOVALS = new ConcurrentHashMap<>();
    /**
     * {@code resource-pack.yml exclusive}: true = the behaviour before 0.73.1 (Core's send removes every other server
     * pack first); false (default) = Core adds its pack beside the others.
     */
    private static volatile boolean exclusive;
    /** 0.85.3: {@code resource-pack.yml client-check}: false = offer the pack to clients that cannot load it, as before. */
    private static volatile boolean clientCheck = true;
    /** Minecraft versions the admin was told about ({@link #offeredTo}). */
    private static final java.util.Set<String> SKIPPED = ConcurrentHashMap.newKeySet();
    /** 0.74.0: foreign packs Core found (server.properties, pushes, owner list, pack plugins) and the merge settings. */
    static final Vystorm.vystorm_core.pack.internal.PackSources SOURCES = new Vystorm.vystorm_core.pack.internal.PackSources();
    private static volatile Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings merge = Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings.OFF;
    private static volatile Vystorm.vystorm_core.pack.internal.PackMerger.Merged lastMerge;
    /** 0.74.0: the admin's answers per foreign pack (merge or leave), kept in resource-pack/answers.yml. */
    static final Vystorm.vystorm_core.pack.internal.PackQuestions QUESTIONS = new Vystorm.vystorm_core.pack.internal.PackQuestions();
    /** Re-pushes of Core's merged pack per player session after a merged source was pushed above it. */
    private static final Map<UUID, Integer> REORDERS = new ConcurrentHashMap<>();
    private static volatile Settings settings;
    /** The include folder as read by the last build, and the modules that build used (include as a module). */
    private static volatile PackInclude.Result included = new PackInclude.Result(Map.of(), List.of());
    private static volatile List<AssetRegistry.Module> builtModules = List.of();
    private static volatile Published published;
    private static volatile List<String> conflicts = List.of();
    private static volatile String activeMode = "off";
    private static String requestedMode = "game-port";
    private static PaperPackListener gameListener;
    private static int gamePort;
    private static volatile HttpServer http;
    private static volatile Listener listener;

    private ResourcePacks() {}

    public static AssetRegistry assets() { ensureLifecycle(); return ASSETS; }

    /** Registriert ein Pack-Modul und plant einen Neuaufbau. */
    public static void register(Plugin owner, String module, List<String> namespaces, Map<String, byte[]> files, int priority) {
        assets().register(owner, module, namespaces, files, priority);
        rebuildSoon();
    }

    public static PackState state(Player player) { return STATES.getOrDefault(player.getUniqueId(), PackState.NOT_SENT); }

    /** Pack geladen und enthält alle geforderten Module in der aktuellen Version. */
    public static boolean hasRequiredAssets(Player player, AssetRequirement requirement) {
        Published current = published;
        if (state(player) != PackState.LOADED || current == null || !current.sha1().equals(SENT_HASH.get(player.getUniqueId()))) return false;
        for (String module : requirement.modules()) if (!ASSETS.hasModule(module)) return false;
        return true;
    }

    /**
     * Whether Core sends its resource pack to players ({@code resource-pack.yml enabled}). When it does not, features that
     * check a player's pack treat everyone as having it (the owner ships the pack another way).
     *
     * @since 0.82.0
     */
    public static boolean sendsPack() { Settings s = settings; return s != null && s.enabled(); }

    /** Sendet das Pack falls nötig; das Ergebnis endet in LOADED, DECLINED oder FAILED. Server-Thread. */
    public static CompletionStage<PackState> ensurePack(Player player) {
        UUID id = player.getUniqueId();
        PackState current = state(player);
        Published pack = published;
        boolean currentHash = pack != null && pack.sha1().equals(SENT_HASH.get(id));
        if (current == PackState.LOADED && currentHash) return CompletableFuture.completedFuture(current);
        CompletableFuture<PackState> future = WAITING.computeIfAbsent(id, key -> new CompletableFuture<>());
        // Download mit aktuellem Hash läuft bereits: nicht erneut senden (sonst doppelter Prompt).
        if (current == PackState.DOWNLOADING && currentHash) return future;
        if (!send(player)) { WAITING.remove(id);future.complete(PackState.FAILED); }
        return future;
    }

    public static Optional<String> hash() { Published current = published; return current == null ? Optional.empty() : Optional.of(current.sha1()); }

    public static List<String> conflicts() { return conflicts; }

    /**
     * The files of Core's pack in the {@code minecraft} namespace (base and overlay folders), as
     * {@code path (module)}, sorted: vanilla files Core's pack replaces. Another server pack that sits above Core's and
     * has the same path replaces Core's file on the client (the pack added later wins per path); for Core's own
     * {@code vystorm_screens} module that breaks screens. Empty before the first build. @since 0.73.1
     */
    public static List<String> minecraftFiles() { return minecraftFiles(builtModules); }

    /** Pure part of {@link #minecraftFiles()}: the module that wins each {@code minecraft} path (builder order). */
    static List<String> minecraftFiles(List<AssetRegistry.Module> modules) {
        Map<String, String> owner = new java.util.TreeMap<>();
        modules.stream().sorted(java.util.Comparator.comparingInt(AssetRegistry.Module::priority).thenComparing(AssetRegistry.Module::id))
                .forEach(m -> m.files().keySet().forEach(path -> { if (vanillaPath(path)) owner.put(path, m.id()); }));
        List<String> out = new java.util.ArrayList<>();
        owner.forEach((path, module) -> out.add(path + " (" + module + ")"));
        return List.copyOf(out);
    }

    /** True for {@code assets/minecraft/...}, also inside an overlay folder. */
    static boolean vanillaPath(String path) {
        PackBuilder.Overlay overlay = PackBuilder.overlayOf(path);
        String rest = overlay == null ? path : path.substring(overlay.directory().length() + 1);
        return rest.startsWith("assets/minecraft/");
    }

    /** Files taken from {@code resource-pack/include/} by the last build, and the entries skipped there. */
    static PackInclude.Result included() { return included; }

    public static Optional<String> url() {
        Published current = published;
        return url(endpoint(null), current == null ? null : current.sha1(), serverIp());
    }

    private static Settings endpoint(Player player) {
        return endpoint(settings, activeMode, gamePort, player);
    }

    static Settings endpoint(Settings s, String transport, int port, Player player) {
        if (s == null || transport.equals("own-port") || transport.equals("external")) return s;
        String address = s.publicHost();
        boolean game = transport.equals("game-port");
        int usePort = port;
        if (game && player != null) {
            try {
                InetSocketAddress virtual = player.getVirtualHost();
                if (virtual != null) address = handshakeHost(virtual.getHostString(), address);
                // the port the player connected to (port forwarding or a proxy in front may differ from the bound port)
                if (virtual != null && virtual.getPort() > 0 && virtual.getPort() <= 65535) usePort = virtual.getPort();
            } catch (RuntimeException | LinkageError unavailable) { /* use the configured address */ }
        }
        return new Settings(s.enabled(), s.sendOnJoin(), s.required(), s.prompt(), s.packFormat(), s.publicUrl(),
                game, s.bind(), usePort, address);
    }

    static String handshakeHost(String name, String fallback) {
        if (name == null || name.isBlank()) return fallback;
        try {
            String host = bracketIpv6(name);
            var uri = java.net.URI.create("http://" + host);
            if (host.equalsIgnoreCase(uri.getHost()) && !isWildcard(host)) return host;
        } catch (IllegalArgumentException invalid) { /* invalid virtual host */ }
        return fallback;
    }

    private static String bracketIpv6(String host) {
        return host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    static Optional<String> url(Settings s, String sha1, String serverIp) {
        if (s == null || sha1 == null) return Optional.empty();
        if (!s.publicUrl().isBlank()) return Optional.of(s.publicUrl());
        if (!s.httpEnabled()) return Optional.empty();
        return Optional.of("http://" + bracketIpv6(host(s, serverIp)) + ":" + s.port() + "/vystorm-pack-" + sha1 + ".zip");
    }

    /** Öffentlicher Host: {@code http.public-host}, sonst {@code server-ip} (außer Wildcard), sonst {@code localhost}. */
    static String host(Settings s, String serverIp) {
        if (!s.publicHost().isBlank()) return s.publicHost();
        if (serverIp != null && !serverIp.isBlank() && !isWildcard(serverIp)) return serverIp;
        return "localhost";
    }

    static boolean isWildcard(String host) { return host.equals("0.0.0.0") || host.equals("::") || host.equals("[::]"); }

    /** true, wenn die berechnete URL für entfernte Clients vermutlich nicht erreichbar ist. */
    static boolean unreachableForRemoteClients(Settings s, String serverIp) {
        if (s == null || !s.enabled() || !s.publicUrl().isBlank() || !s.httpEnabled()) return false;
        String host = host(s, serverIp).toLowerCase(Locale.ROOT);
        return host.equals("localhost") || host.startsWith("127.") || host.equals("::1") || host.equals("[::1]") || isWildcard(host);
    }

    private static String serverIp() {
        try { return Bukkit.getServer() == null ? "" : Bukkit.getIp(); } catch (RuntimeException ignored) { return ""; }
    }

    /**
     * 0.85.3: whether the player's client can load Core's pack at all ({@link PackClients}). When it cannot, nothing is
     * offered (the state stays {@link PackState#NOT_SENT}, so plugins use their way without the pack) and the admin gets
     * one line per Minecraft version.
     */
    private static boolean offeredTo(Player player, Settings s) {
        if (!clientCheck) return true;
        PackClients.Client client = PackClients.of(player);
        int max = PackBuilder.maxFormat(s.packFormat(), ServerPackFormat.resourceMajor());
        if (PackClients.covers(client, s.packFormat(), max)) return true;
        if (SKIPPED.add(client.minecraft())) logger().info(PackClients.skippedLine(player.getName(), client, s.packFormat(), max));
        return false;
    }

    private static boolean send(Player player) {
        if (gameListener != null && knownHub()) fallback(main.getPlugin(), "proxy hub detected");
        Settings s = endpoint(player);
        Published current = published;
        if (s == null || !s.enabled() || current == null) return false;
        String serverIp = serverIp();
        if (!s.required() && Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.bool(main.getPlugin(), player, "chest-menus", false)) return false;
        if (!offeredTo(player, s)) return false;
        if (unreachableForRemoteClients(s, serverIp)) {
            var address = player.getAddress();
            if (address == null || address.getAddress() == null || !address.getAddress().isLoopbackAddress()) return false;
        }
        Optional<String> url = url(s, current.sha1(), serverIp);
        if (url.isEmpty()) return false;
        SENT_HASH.put(player.getUniqueId(), current.sha1());
        setState(player, PackState.DOWNLOADING);
        Component prompt = DEFAULT_PROMPTS.contains(s.prompt().trim())
                ? Vystorm.vystorm_core.lang.Localization.get().core().component(player, "pack.prompt") : Component.text(s.prompt());
        byte[] hash = HexFormat.of().parseHex(current.sha1());
        if (exclusive) {
            // Before 0.73.1 and with exclusive: true: removes every server pack of the player, then pushes Core's.
            Vystorm.vystorm_core.compat.PlatformCompat.setResourcePack(player, PACK_ID, url.get(), hash, prompt, s.required());
        } else {
            // Push only: other packs stay; a pack with Core's id that the client already has is replaced by the client.
            watch(player);
            Vystorm.vystorm_core.compat.PlatformCompat.addResourcePack(player, PACK_ID, url.get(), hash, prompt, s.required());
        }
        return true;
    }

    /** Core's pack id (the same on every server and in every version). @since 0.73.1 */
    public static UUID packId() { return PACK_ID; }

    /** Whether {@code resource-pack.yml exclusive} is on (Core's send removes all other server packs). @since 0.73.1 */
    public static boolean exclusive() { return exclusive; }

    private static void watch(Player player) {
        Plugin core = main.getPlugin();
        if (core == null) return;
        PackWatch.attach(player, PACK_ID, (id, removal) -> {
            if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> {
                Player online = Bukkit.getPlayer(id);
                if (online != null) removedByOther(online, removal == PackWatch.Removal.ALL);
            });
        }, (id, push) -> {
            if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> {
                Player online = Bukkit.getPlayer(id);
                if (online != null) foreignPushed(online, push);
            });
        });
    }

    /** What Core does with a foreign source now: merge, leave, or wait for the admin's answer (0.74.0). */
    static Vystorm.vystorm_core.pack.internal.PackQuestions.Decision decision(Vystorm.vystorm_core.pack.internal.PackSources.Source s) {
        return QUESTIONS.decision(s, merge);
    }

    /** True when the source goes into Core's pack: the admin (or the policy, or merge.sources) said merge. */
    static boolean merging(Vystorm.vystorm_core.pack.internal.PackSources.Source s) {
        return decision(s) == Vystorm.vystorm_core.pack.internal.PackQuestions.Decision.MERGE;
    }

    /**
     * Another plugin pushed a pack to a player (0.74.0). Server thread. The source is recorded for
     * {@code /vadmin pack sources}. Not answered yet: the admin is asked (console block, chat for online admins), and
     * nothing is fetched or merged. Answered "leave" (or excluded): nothing happens. Answered "merge": a new or changed
     * source is fetched off-thread and the pack rebuilt; if the source is already in Core's pack and was pushed ABOVE
     * Core's, Core pushes its pack again so it is on top (at most {@link #MAX_READDS} times per player session).
     *
     * @return "ask", "fetch", "reorder" or "recorded"
     */
    static String foreignPushed(Player player, PackWatch.Push push) {
        boolean changed = SOURCES.pushed(player.getUniqueId(), push.id(), push.url(), push.hash(), push.required());
        var source = SOURCES.get("push:" + push.id());
        if (source == null) return "recorded";
        var d = decision(source);
        if (d == Vystorm.vystorm_core.pack.internal.PackQuestions.Decision.PENDING) { PackAsk.detected(source); return "ask"; }
        if (d == Vystorm.vystorm_core.pack.internal.PackQuestions.Decision.LEAVE) return "recorded";
        if (changed) { fetchSoon(List.of(source)); return "fetch"; }
        if (source.status == Vystorm.vystorm_core.pack.internal.PackSources.Status.MERGED) {
            PackState state = state(player);
            if (state != PackState.LOADED && state != PackState.DOWNLOADING) return "recorded";
            int n = REORDERS.merge(player.getUniqueId(), 1, Integer::sum);
            if (n > MAX_READDS) return "recorded";
            Plugin core = main.getPlugin();
            if (core != null && core.isEnabled()) Bukkit.getScheduler().runTaskLater(core, () -> { if (player.isOnline()) send(player); }, READD_DELAY_TICKS);
            return "reorder";
        }
        return "recorded";
    }

    /**
     * Discovers the server.properties pack, the owner list and known pack plugins' zips (server thread, 0.74.0), and
     * hands every source that still waits for the admin's answer to {@link PackAsk#detected}. Nothing is downloaded
     * here: URLs are only recorded.
     */
    static void discover(Plugin core) {
        try {
            String url = Bukkit.getResourcePack();
            if (url != null && !url.isBlank()) SOURCES.serverProperties(url, Bukkit.getResourcePackHash(), Bukkit.isResourcePackRequired());
        } catch (RuntimeException | LinkageError unavailable) { /* not on this server */ }
        java.nio.file.Path serverDir = core.getDataFolder().getAbsoluteFile().getParentFile().getParentFile().toPath();
        for (String spec : merge.sources()) SOURCES.owner(spec, serverDir);
        java.nio.file.Path plugins = core.getDataFolder().getAbsoluteFile().getParentFile().toPath();
        for (String name : Vystorm.vystorm_core.pack.internal.PackSources.PLUGIN_OUTPUTS.keySet())
            if (Bukkit.getPluginManager().getPlugin(name) != null) SOURCES.pluginOutput(name, plugins);
        for (var s : SOURCES.list())
            if (decision(s) == Vystorm.vystorm_core.pack.internal.PackQuestions.Decision.PENDING) PackAsk.detected(s);
    }

    /** The fetcher with the current settings (cache under resource-pack/cache). */
    static Vystorm.vystorm_core.pack.internal.PackFetcher fetcher(Plugin core) {
        java.util.Set<String> hosts = new java.util.HashSet<>();
        for (String h : merge.allowHosts()) hosts.add(h.toLowerCase(Locale.ROOT));
        Settings s = settings;
        if (s != null && !s.publicHost().isBlank()) hosts.add(s.publicHost().toLowerCase(Locale.ROOT));
        String ip = serverIp();
        if (ip != null && !ip.isBlank()) hosts.add(ip.toLowerCase(Locale.ROOT));
        return new Vystorm.vystorm_core.pack.internal.PackFetcher(new File(core.getDataFolder(), "resource-pack/cache").toPath(), merge.maxBytes(), hosts,
                Vystorm.vystorm_core.pack.internal.PackFetcher.dns(), Vystorm.vystorm_core.pack.internal.PackFetcher.javaHttp());
    }

    /** Fetches the given sources on a virtual thread, then rebuilds on the server thread. */
    static void fetchSoon(List<Vystorm.vystorm_core.pack.internal.PackSources.Source> list) { fetchSoon(list, null); }

    /**
     * As {@link #fetchSoon(List)}; {@code asker} (the admin who answered "merge", may be null) is told when a pack
     * cannot be merged. A failed or broken pack is never merged partly: it stays a separate pack and Core's pack
     * builds without it.
     */
    static void fetchSoon(List<Vystorm.vystorm_core.pack.internal.PackSources.Source> list, org.bukkit.command.CommandSender asker) {
        Plugin core = main.getPlugin();
        if (core == null || list.isEmpty()) return;
        var f = fetcher(core);
        var m = merge;
        Thread.ofVirtual().name("vystorm-pack-fetch").start(() -> {
            List<Vystorm.vystorm_core.pack.internal.PackSources.Source> failed = new java.util.ArrayList<>();
            for (var s : list) {
                try {
                    Vystorm.vystorm_core.pack.internal.PackSources.fetch(s, f, m);
                    if (s.zip != null && core.isEnabled()) {
                        try { s.conflicts = trialConflicts(s); } catch (RuntimeException listOnly) { /* only the listing is missing */ }
                    }
                } catch (RuntimeException | OutOfMemoryError failure) {
                    s.status = Vystorm.vystorm_core.pack.internal.PackSources.Status.NOT_MERGEABLE;
                    s.note = "could not be read: " + failure + "; it stays a separate pack";
                    s.zip = null;
                }
                if (s.status == Vystorm.vystorm_core.pack.internal.PackSources.Status.NOT_MERGEABLE) {
                    core.getLogger().warning("[ResourcePacks] " + s.key + " is not merged: " + s.note + ". The Vystorm pack is sent without it.");
                    failed.add(s);
                }
            }
            if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> {
                if (asker != null) for (var s : failed) Vystorm.vystorm_core.lang.Localization.get().core().send(asker, "pack.ask.merge-failed", "name", PackAsk.name(s), "reason", s.note);
                PackAsk.refreshPanels();
                rebuildSoon();
            });
        });
    }

    /**
     * What merging {@code s} would change, from a trial merge in memory: the packs already answered with "merge" plus
     * this one, with Core's current files on top (0.74.0). Nothing is published. Worker thread.
     */
    static Vystorm.vystorm_core.pack.internal.PackQuestions.Conflicts trialConflicts(Vystorm.vystorm_core.pack.internal.PackSources.Source s) {
        Settings st = settings;
        List<AssetRegistry.Module> modules = builtModules.isEmpty() ? ASSETS.modules() : builtModules;
        Map<String, byte[]> coreFiles = PackBuilder.files(modules, st == null ? DEFAULT_PACK_FORMAT : st.packFormat(), "Vystorm", new java.util.ArrayList<>());
        var layers = SOURCES.layers(merge, x -> x == s || merging(x));
        var trial = Vystorm.vystorm_core.pack.internal.PackMerger.merge(layers, coreFiles, Vystorm.vystorm_core.pack.internal.PackMerger.protectedPaths(coreFiles));
        return Vystorm.vystorm_core.pack.internal.PackQuestions.conflicts(s.key, trial, PackAsk.FIRST_PATHS);
    }

    /**
     * Core's file map merged with the ready foreign sources (0.74.0). Returns null when nothing is merged or the
     * self-check failed (then Core's own pack is used and the reason logged).
     */
    static Vystorm.vystorm_core.pack.internal.PackMerger.Merged mergeInto(Map<String, byte[]> coreFiles, Logger log) {
        List<Vystorm.vystorm_core.pack.internal.PackMerger.Layer> layers;
        Vystorm.vystorm_core.pack.internal.PackMerger.Merged merged;
        try {
            layers = SOURCES.layers(merge, ResourcePacks::merging);
            if (layers.isEmpty()) { SOURCES.markMerged(java.util.Set.of()); return null; }
            merged = Vystorm.vystorm_core.pack.internal.PackMerger.merge(layers, coreFiles, Vystorm.vystorm_core.pack.internal.PackMerger.protectedPaths(coreFiles));
        } catch (RuntimeException | OutOfMemoryError failure) {
            // 0.74.0: a merge that breaks never takes Core's own pack with it
            log.log(Level.WARNING, "[ResourcePacks] The other packs could not be merged, Core sends its own pack instead", failure);
            SOURCES.markMerged(java.util.Set.of());
            return null;
        }
        if (!merged.selfCheck().isEmpty()) {
            log.warning("[ResourcePacks] Merged pack failed its self-check, Core sends its own pack instead: " + merged.selfCheck());
            SOURCES.markMerged(java.util.Set.of());
            return null;
        }
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (var l : layers) keys.add(l.key());
        SOURCES.markMerged(keys);
        return merged;
    }

    /** The last merge (null before one ran) and the merge settings, for /vadmin pack. */
    static Vystorm.vystorm_core.pack.internal.PackMerger.Merged lastMerge() { return lastMerge; }
    static Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings mergeSettings() { return merge; }

    /**
     * {@code /vadmin pack merge}: fetches every source the settings allow (also while merging is off), merges them
     * with Core's current files in memory and hands the report lines to {@code done} on the server thread. Nothing is
     * published. The full report is written to {@code resource-pack/merge-preview.txt}.
     */
    static void preview(java.util.function.Consumer<List<String>> done) {
        Plugin core = main.getPlugin();
        Settings s = settings;
        if (core == null || s == null) { done.accept(List.of("Core's pack is not set up")); return; }
        discover(core);
        var f = fetcher(core);
        var m = merge;
        var list = SOURCES.list();
        List<AssetRegistry.Module> modules = builtModules.isEmpty() ? ASSETS.modules() : builtModules;
        Thread.ofVirtual().name("vystorm-pack-preview").start(() -> {
            List<String> lines = new java.util.ArrayList<>();
            for (var src : list) {
                if (src.zip == null) Vystorm.vystorm_core.pack.internal.PackSources.fetch(src, f, m);
                lines.add(src.key + ": " + src.status.name().toLowerCase(Locale.ROOT) + " " + src.note);
            }
            var layers = SOURCES.layers(m);
            Map<String, byte[]> coreFiles = PackBuilder.files(modules, s.packFormat(), "Vystorm", new java.util.ArrayList<>());
            var merged = Vystorm.vystorm_core.pack.internal.PackMerger.merge(layers, coreFiles, Vystorm.vystorm_core.pack.internal.PackMerger.protectedPaths(coreFiles));
            List<String> report = Vystorm.vystorm_core.pack.internal.PackMerger.describe(merged, Map.of());
            try { Files.write(new File(core.getDataFolder(), "resource-pack/merge-preview.txt").toPath(), report); } catch (IOException ignored) { }
            lines.add("merge of " + layers.size() + " packs: " + report.getFirst() + (merged.selfCheck().isEmpty() ? "" : "; self-check: " + merged.selfCheck()));
            for (var l : merged.report()) if (l.outcome() != Vystorm.vystorm_core.pack.internal.PackMerger.Outcome.MERGED) lines.add("  " + l);
            if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> done.accept(lines));
        });
    }

    /**
     * Someone else removed Core's pack from the player ({@code all}: every server pack). Server thread. Core marks the
     * pack as not sent and puts it back after {@link #READD_DELAY_TICKS}, at most {@link #MAX_READDS} times per player
     * session; after that it logs one line with the situation and the fix and stops. Nothing happens for a player who
     * declined the pack, whose download failed, or who never got it.
     *
     * @return what Core does: "readd", "gave-up" (logged once), or "ignored"
     */
    static String removedByOther(Player player, boolean all) {
        if (exclusive) return "ignored";
        UUID id = player.getUniqueId();
        PackState state = state(player);
        if (state != PackState.LOADED && state != PackState.DOWNLOADING && state != PackState.OUTDATED) return "ignored";
        SENT_HASH.remove(id);
        setState(player, PackState.NOT_SENT);
        int count = REMOVALS.merge(id, 1, Integer::sum);
        String what = all ? "removed all server resource packs" : "removed the Vystorm pack";
        if (count > MAX_READDS) {
            if (count == MAX_READDS + 1) logger().warning(gaveUpLine(player.getName(), what));
            return "gave-up";
        }
        logger().info("[ResourcePacks] " + player.getName() + ": another plugin or the server " + what
                + " (Core's included); Core adds its pack again on top (" + count + " of " + MAX_READDS + " this session).");
        Plugin core = main.getPlugin();
        if (core != null && core.isEnabled()) Bukkit.getScheduler().runTaskLater(core, () -> {
            if (player.isOnline() && state(player) == PackState.NOT_SENT) send(player);
        }, READD_DELAY_TICKS);
        return "readd";
    }

    /** The one warning after {@link #MAX_READDS} re-adds: what happens and how the owner fixes it. */
    static String gaveUpLine(String player, String what) {
        return "[ResourcePacks] " + player + ": another plugin or the server " + what + " again, so Core stops adding its pack for this player"
                + " until they rejoin (screens fall back to chest menus). Fix: the other plugin should ADD its pack"
                + " (Player#addResourcePack, or an adventure request without replace) instead of setResourcePack, or put its files"
                + " into Core's pack (plugins/vystorm_core/resource-pack/include/). Set exclusive: true in resource-pack.yml only if"
                + " Core's pack should be the one and only pack.";
    }

    /** Neuaufbau gebündelt im nächsten Tick; ZIP-Bau läuft auf einem virtuellen Thread. */
    public static void rebuildSoon() {
        Plugin core = main.getPlugin();
        if (core == null || !core.isEnabled() || settings == null || !REBUILD_QUEUED.compareAndSet(false, true)) return;
        Bukkit.getScheduler().runTaskLater(core, () -> {
            REBUILD_QUEUED.set(false);
            Settings s = settings;
            if (s == null) return;
            if (!ASSETS.modules().isEmpty() && HTTP_TRIED.compareAndSet(false, true)) startHttp(core);
            long revision = ASSETS.revision();
            List<AssetRegistry.Module> registered = ASSETS.modules();
            Thread.ofVirtual().name("vystorm-pack-build").start(() -> {
                try {
                    // 0.73.1: the owner's include folder, lowest priority (modules win, conflicts listed)
                    PackInclude.Result include = PackInclude.read(new File(core.getDataFolder(), "resource-pack/include").toPath());
                    included = include;
                    for (String skipped : include.skipped()) core.getLogger().warning("[ResourcePacks] include/ " + skipped);
                    List<AssetRegistry.Module> modules = new java.util.ArrayList<>(registered);
                    AssetRegistry.Module extra = PackInclude.module(core, include);
                    if (extra != null) modules.add(extra);
                    builtModules = List.copyOf(modules);
                    List<String> moduleConflicts = new java.util.ArrayList<>();
                    Map<String, byte[]> files = PackBuilder.files(modules, s.packFormat(), "Vystorm", moduleConflicts);
                    // 0.74.0: foreign packs the admin answered with "merge" (or the policy, or merge.sources), below Core's files
                    var merged = mergeInto(files, core.getLogger());
                    lastMerge = merged;
                    if (merged != null) {
                        files = merged.files();
                        List<String> report = Vystorm.vystorm_core.pack.internal.PackMerger.describe(merged, Map.of());
                        Files.write(new File(core.getDataFolder(), "resource-pack/merge-report.txt").toPath(), report);
                        core.getLogger().info("[ResourcePacks] Merged other packs into Core's pack: " + report.getFirst() + "; details in resource-pack/merge-report.txt");
                    }
                    PackBuilder.Built built = PackBuilder.zip(files, moduleConflicts);
                    File out = new File(core.getDataFolder(), "resource-pack/vystorm-pack.zip");
                    out.getParentFile().mkdirs();
                    Files.write(out.toPath(), built.zip());
                    if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> publish(built, revision));
                } catch (IOException | RuntimeException failure) {
                    core.getLogger().log(Level.WARNING, "Resource pack could not be built", failure);
                }
            });
        }, 20L);
    }

    /**
     * Übernimmt ein fertiges Pack, sofern es nicht älter als das veröffentlichte ist. Hat sich der Hash geändert
     * (auch beim allerersten Build), bekommen alle Online-Spieler das neue Pack. Server-Thread.
     *
     * @return false, wenn der Build veraltet war und verworfen wurde
     */
    static synchronized boolean publish(PackBuilder.Built built, long revision) {
        Published previous = published;
        if (previous != null && revision < previous.revision()) return false;
        boolean changed = previous == null || !previous.sha1().equals(built.sha1());
        published = new Published(built.zip(), built.sha1(), revision);
        conflicts = built.conflicts();
        Logger log = logger();
        for (String conflict : conflicts) log.warning("[ResourcePacks] Asset conflict " + conflict);
        if (changed) log.info("[ResourcePacks] Pack " + built.sha1().substring(0, 10) + " with " + built.files() + " files from "
                + ASSETS.modules().size() + " modules" + url().map(u -> " at " + u).orElse(" (no URL configured)")
                + (servesItself(settings) && !requestedMode.equals("off") && gameListener == null && http == null ? "; the built-in HTTP server is not running, so clients cannot download it from there" : ""));
        if (!changed) return true;
        Settings s = settings;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (STATES.get(player.getUniqueId()) == PackState.LOADED) setState(player, PackState.OUTDATED);
            if (s != null && s.sendOnJoin()) send(player);
        }
        return true;
    }

    /** True when the pack URL points at Core's own HTTP server. */
    private static boolean servesItself(Settings s) { return s != null && s.enabled() && s.httpEnabled() && s.publicUrl().isBlank(); }

    private static Logger logger() {
        Plugin core = main.getPlugin();
        return core == null ? Logger.getLogger("vystorm_core") : core.getLogger();
    }

    private static void setState(Player player, PackState state) {
        PackState previous = STATES.put(player.getUniqueId(), state);
        if (previous != state) Bukkit.getPluginManager().callEvent(new PackStateChangeEvent(player, previous == null ? PackState.NOT_SENT : previous, state));
        if (state == PackState.LOADED || state == PackState.FAILED || state == PackState.DECLINED) {
            CompletableFuture<PackState> future = WAITING.remove(player.getUniqueId());
            if (future != null) future.complete(state);
        }
    }

    static PackState map(PlayerResourcePackStatusEvent.Status status) {
        return switch (status) {
            case SUCCESSFULLY_LOADED -> PackState.LOADED;
            case DECLINED -> PackState.DECLINED;
            case ACCEPTED, DOWNLOADED -> PackState.DOWNLOADING;
            default -> PackState.FAILED;
        };
    }

    /** resource-pack.yml was unreadable in this run: it was moved aside and is not written again until a restart. */
    private static volatile boolean settingsFileBroken;

    private static Settings loadSettings(Plugin core) {
        YamlConfiguration yaml = loadSettingsYaml(new File(core.getDataFolder(), "resource-pack.yml").toPath(), core.getLogger());
        Settings raw = new Settings(yaml.getBoolean("enabled"), yaml.getBoolean("send-on-join"), yaml.getBoolean("required"), yaml.getString("prompt", ""),
                yaml.getInt("pack-format"), yaml.getString("public-url", ""), yaml.getBoolean("http.enabled"), yaml.getString("http.bind", "0.0.0.0"),
                yaml.getInt("http.port"), yaml.getString("http.public-host", "").isBlank() ? core.getConfig().getString("pack-public-address", "") : yaml.getString("http.public-host"));
        requestedMode = requestedMode(yaml);
        if (!List.of("game-port", "own-port", "off").contains(requestedMode)) {
            core.getLogger().warning("[ResourcePacks] Unknown http.mode '" + requestedMode + "', using own-port");
            requestedMode = "own-port";
        }
        exclusive = yaml.getBoolean("exclusive", false);
        clientCheck = yaml.getBoolean("client-check", true);
        long maxMb = Math.max(1, Math.min(1024, yaml.getLong("merge.max-size-mb", 100)));
        String policyValue = yaml.getString("merge.policy", "ask");
        if (!Vystorm.vystorm_core.pack.internal.PackQuestions.Policy.known(policyValue))
            core.getLogger().warning("[ResourcePacks] resource-pack.yml: merge.policy '" + policyValue + "' is not ask, merge or leave; using ask");
        merge = new Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings(Vystorm.vystorm_core.pack.internal.PackQuestions.Policy.of(policyValue),
                yaml.getBoolean("merge.from-server-properties", true), yaml.getBoolean("merge.from-pushed", true), yaml.getBoolean("merge.from-plugin-outputs", true),
                List.copyOf(yaml.getStringList("merge.sources")), java.util.Set.copyOf(yaml.getStringList("merge.exclude")), List.copyOf(yaml.getStringList("merge.order")),
                maxMb << 20, java.util.Set.copyOf(yaml.getStringList("merge.allow-hosts")));
        List<String> problems = new java.util.ArrayList<>();
        Settings valid = validate(raw, problems);
        for (String problem : problems) core.getLogger().warning("[ResourcePacks] resource-pack.yml: " + problem);
        return valid;
    }

    /**
     * Reads {@code resource-pack.yml} with defaults and writes missing defaults back atomically. An unreadable file is
     * moved aside ({@link AtomicFiles#readYaml}); then the defaults are used in memory and nothing is written until the
     * next restart.
     */
    static YamlConfiguration loadSettingsYaml(java.nio.file.Path file, Logger log) {
        YamlConfiguration yaml = settingsFileBroken ? null : AtomicFiles.readYaml(file, log);
        if (yaml == null) settingsFileBroken = true;
        if (yaml == null) yaml = new YamlConfiguration();
        yaml.addDefault("enabled", true);
        yaml.addDefault("send-on-join", true);
        yaml.addDefault("required", false);
        // The default prompt is shown in each player's language (lang key pack.prompt); any other text as written.
        yaml.addDefault("prompt", "Vystorm needs its resource pack for custom items and interfaces.");
        yaml.addDefault("pack-format", DEFAULT_PACK_FORMAT);
        yaml.addDefault("public-url", "");
        yaml.addDefault("http.enabled", true);
        yaml.addDefault("http.mode", "game-port");
        yaml.addDefault("http.bind", "0.0.0.0");
        yaml.addDefault("http.port", DEFAULT_PORT);
        yaml.addDefault("http.public-host", "");
        // 0.73.1: false = Core adds its pack beside other server packs; true = Core's send removes all others first.
        yaml.addDefault("exclusive", false);
        // 0.85.3: true = players whose Minecraft version cannot load the pack (older than pack-format) are not asked to download it.
        yaml.addDefault("client-check", true);
        // 0.74.0: fold other server packs into Core's pack. merge.policy ask (default) = the admin is asked once per pack;
        // merge / leave = the same answer for every pack, no questions. A merge.enabled: true written by an unreleased
        // 0.74.0 build counts as merge when no policy is set yet.
        if (!yaml.contains("merge.policy", true) && yaml.contains("merge.enabled", true))
            yaml.set("merge.policy", yaml.getBoolean("merge.enabled") ? "merge" : "ask");
        if (yaml.contains("merge.enabled", true)) yaml.set("merge.enabled", null);
        yaml.addDefault("merge.policy", "ask");
        if (!yaml.contains("merge.policy", true)) yaml.set("merge.policy", "ask");
        try {
            if (yaml.getComments("merge.policy").isEmpty())
                yaml.setComments("merge.policy", List.of(
                        "Other server packs (server.properties, packs other plugins send, pack plugins' zips):",
                        "ask = Core asks the admin once per pack (console, chat, /vadmin pack) and merges only after 'merge';",
                        "merge = merge every pack without asking; leave = never merge, keep them as separate packs.",
                        "Answers are kept in resource-pack/answers.yml."));
        } catch (RuntimeException | LinkageError noComments) { /* servers without YAML comments keep the file without them */ }
        yaml.addDefault("merge.from-server-properties", true);
        yaml.addDefault("merge.from-pushed", true);
        yaml.addDefault("merge.from-plugin-outputs", true);
        yaml.addDefault("merge.sources", List.of());
        yaml.addDefault("merge.exclude", List.of());
        yaml.addDefault("merge.order", List.of());
        yaml.addDefault("merge.max-size-mb", 100);
        yaml.addDefault("merge.allow-hosts", List.of());
        yaml.options().copyDefaults(true);
        if (settingsFileBroken) return yaml;
        try {
            AtomicFiles.write(file, yaml);
        } catch (IOException failure) {
            log.log(Level.WARNING, "[ResourcePacks] " + file + " could not be saved; using the loaded values", failure);
        }
        return yaml;
    }

    /** Prüft Port, Pack-Format und das URL-Schema; ungültige Werte werden durch Defaults ersetzt und in {@code problems} gemeldet. */
    static Settings validate(Settings s, List<String> problems) {
        int port = s.port();
        if (port < 1 || port > 65535) { problems.add("http.port " + port + " is outside 1-65535; using " + DEFAULT_PORT);port = DEFAULT_PORT; }
        int format = s.packFormat();
        if (format < 1) { problems.add("pack-format " + format + " is invalid; using " + DEFAULT_PACK_FORMAT);format = DEFAULT_PACK_FORMAT; }
        String publicUrl = s.publicUrl() == null ? "" : s.publicUrl().trim();
        if (!publicUrl.isEmpty()) {
            String lower = publicUrl.toLowerCase(Locale.ROOT);
            boolean ok = lower.startsWith("http://") || lower.startsWith("https://");
            try { if (ok) java.net.URI.create(publicUrl).toURL(); } catch (IllegalArgumentException | java.net.MalformedURLException failure) { ok = false; }
            if (!ok) { problems.add("public-url '" + publicUrl + "' is not an http(s) URL and is ignored");publicUrl = ""; }
        }
        String bind = s.bind() == null || s.bind().isBlank() ? "0.0.0.0" : s.bind().trim();
        String publicHost = s.publicHost() == null ? "" : s.publicHost().trim();
        if (!publicHost.isEmpty()) {
            try {
                var address = java.net.URI.create("http://" + publicHost);
                if (address.getHost() == null || address.getPort() != -1 || address.getUserInfo() != null
                        || !address.getRawPath().isEmpty() || address.getQuery() != null || address.getFragment() != null)
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) {
                problems.add("The public pack hostname must be a hostname without a port or path; using server-ip");
                publicHost = "";
            }
        }
        String prompt = s.prompt() == null ? "" : s.prompt();
        return new Settings(s.enabled(), s.sendOnJoin(), s.required(), prompt, format, publicUrl, s.httpEnabled(), bind, port, publicHost);
    }

    /** Antwort des HTTP-Servers für einen Pfad: die ZIP-Bytes nur für den exakten Pfad des veröffentlichten Hashes, sonst null (404). */
    static byte[] serve(Published current, String path) {
        if (current == null || path == null) return null;
        return path.equals("/vystorm-pack-" + current.sha1() + ".zip") ? current.zip() : null;
    }

    static String requestedMode(YamlConfiguration yaml) {
        // Bukkit's YAML reader also accepts an unquoted "off" as boolean false.
        if (Boolean.FALSE.equals(yaml.get("http.mode"))) return "off";
        return yaml.getString("http.mode", "game-port").trim().toLowerCase(Locale.ROOT);
    }

    static String mode(String requested, boolean enabled, String publicUrl, boolean proxy) {
        if (!publicUrl.isBlank()) return "external";
        if (!enabled || requested.equals("off")) return "off";
        return proxy && requested.equals("game-port") ? "own-port" : requested;
    }

    private static boolean knownHub() {
        var network = Vystorm.vystorm_core.network.paper.PaperNetwork.network();
        return network.connected() || !network.serverName().isBlank();
    }

    private static boolean proxyConfigured(Plugin core) {
        var config = core.getConfig();
        String networkMode = config.getString("network.enabled", "auto").trim().toLowerCase(Locale.ROOT);
        if (knownHub() || List.of("true", "on", "yes").contains(networkMode)
                || !config.getString("network.hub.host", "").isBlank()) return true;
        var root = core.getDataFolder().getAbsoluteFile().getParentFile().getParentFile();
        return proxyFlag(new File(root, "spigot.yml"), "settings.bungeecord")
                || proxyFlag(new File(root, "config/paper-global.yml"), "proxies.velocity.enabled", "proxies.proxy-protocol");
    }

    private static boolean proxyFlag(File file, String... paths) {
        if (!file.isFile()) return false;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String path : paths) if (yaml.getBoolean(path)) return true;
        return false;
    }

    private static void startHttp(Plugin core) {
        Settings s = settings;
        boolean proxy = servesItself(s) && requestedMode.equals("game-port") && proxyConfigured(core);
        activeMode = s.enabled() ? mode(requestedMode, s.httpEnabled(), s.publicUrl(), proxy) : "off";
        if (proxy) core.getLogger().info("[ResourcePacks] Proxy owns the public game port; using own-port");
        if (activeMode.equals("game-port")) {
            try {
                gamePort = Bukkit.getPort();
                gameListener = new PaperPackListener(gamePort, path -> serve(published, path), reason -> {
                    if (core.isEnabled()) Bukkit.getScheduler().runTask(core, () -> {
                        if (gameListener == null) return;
                        fallback(core, reason);
                        if (http != null) {
                            for (Player player : Bukkit.getOnlinePlayers())
                                if (state(player) == PackState.DOWNLOADING) send(player);
                        }
                    });
                });
            } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
                fallback(core, unavailable.toString());
                return;
            }
        } else if (activeMode.equals("own-port")) startOwnHttp(core);
        logMode(core);
    }

    private static void fallback(Plugin core, String reason) {
        if (gameListener != null) gameListener.close();
        gameListener = null;
        if (reason != null && (reason.contains("ClassNotFoundException") || reason.contains("NoClassDefFoundError")))
            // expected on Spigot and other servers without the Paper network hook: not a problem, just the other transport
            core.getLogger().info("[ResourcePacks] This server has no Paper network hook; the pack is hosted on its own HTTP port");
        else core.getLogger().warning("[ResourcePacks] Game-port hosting unavailable (" + reason + "); trying own-port");
        activeMode = "own-port";
        startOwnHttp(core);
        logMode(core);
    }

    private static void logMode(Plugin core) {
        String address = activeMode.equals("game-port") ? "http://<join-host>:" + gamePort + "/vystorm-pack-<sha1>.zip"
                : url(endpoint(null), "<sha1>", serverIp()).orElse("(no URL)");
        core.getLogger().info("[ResourcePacks] Pack hosting " + activeMode + " " + address);
    }

    private static void startOwnHttp(Plugin core) {
        Settings s = settings;
        if (!s.enabled() || !s.httpEnabled() || !s.publicUrl().isBlank()) return;
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(s.bind(), s.port()), 0);
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                try (exchange) {
                    String method = exchange.getRequestMethod();
                    if (!"GET".equals(method) && !"HEAD".equals(method)) { exchange.sendResponseHeaders(405, -1);return; }
                    byte[] body = serve(published, exchange.getRequestURI().toASCIIString());
                    if (body == null) { exchange.sendResponseHeaders(404, -1);return; }
                    exchange.getResponseHeaders().add("Content-Type", "application/zip");
                    if ("HEAD".equals(method)) {
                        exchange.getResponseHeaders().set("Content-Length", Integer.toString(body.length));
                        exchange.sendResponseHeaders(200, -1);
                        return;
                    }
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
                }
            });
            server.start();
            http = server;
        } catch (IOException | RuntimeException failure) {
            core.getLogger().warning("[ResourcePacks] HTTP server on port " + s.port() + " could not start (" + failure.getMessage()
                    + "); set http.port or public-url in resource-pack.yml");
            http = null;
            activeMode = "off";
            return;
        }
        if (unreachableForRemoteClients(s, serverIp()))
            core.getLogger().warning("[ResourcePacks] The pack URL points to '" + host(s, serverIp()) + "' and cannot be reached by remote players."
                    + " Set http.public-host or public-url in resource-pack.yml, otherwise every download ends in FAILED.");
    }

    /**
     * Initialisiert Einstellungen, HTTP-Server und Listener. Wird von Core in {@code onEnable} aufgerufen, damit die
     * Initialisierung nicht vom ersten (evtl. asynchronen) Aufrufer abhängt. Mehrfachaufrufe sind wirkungslos.
     */
    public static void initialize() { ensureLifecycle(); }

    private static void ensureLifecycle() {
        if (LIFECYCLE.get() || Bukkit.getServer() == null || !Bukkit.isPrimaryThread()) return;
        Plugin core = main.getPlugin();
        if (core == null || !core.isEnabled() || !LIFECYCLE.compareAndSet(false, true)) return;
        settings = loadSettings(core);
        PackAsk.start(core);
        discover(core);
        // 0.74.0: only sources answered with "merge" are fetched; nothing is downloaded for a question
        fetchSoon(SOURCES.list().stream().filter(ResourcePacks::merging).toList());
        Listener created = new Listener() {
            @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST) public void onJoinEarly(PlayerJoinEvent event) {
                // 0.74.0: watch before other plugins' join handlers push their packs
                if (!exclusive) watch(event.getPlayer());
            }
            @EventHandler public void onJoin(PlayerJoinEvent event) {
                STATES.put(event.getPlayer().getUniqueId(), PackState.NOT_SENT);
                Settings s = settings;
                if (s != null && s.sendOnJoin() && !ASSETS.modules().isEmpty()) send(event.getPlayer());
                PackAsk.joined(event.getPlayer());
            }
            @EventHandler public void onQuit(PlayerQuitEvent event) {
                UUID id = event.getPlayer().getUniqueId();
                STATES.remove(id);
                SENT_HASH.remove(id);
                REMOVALS.remove(id);
                REORDERS.remove(id);
                SOURCES.quit(id);
                CompletableFuture<PackState> future = WAITING.remove(id);
                if (future != null) future.complete(PackState.FAILED);
            }
            @EventHandler public void onStatus(PlayerResourcePackStatusEvent event) {
                status(event.getPlayer(), event.getID(), event.getStatus());
            }
            @EventHandler public void onDisable(PluginDisableEvent event) {
                if (event.getPlugin() == core) { shutdown();return; }
                if (ASSETS.modules().stream().anyMatch(module -> module.owner() == event.getPlugin())) {
                    ASSETS.unregisterAll(event.getPlugin());
                    rebuildSoon();
                }
            }
        };
        listener = created;
        Bukkit.getPluginManager().registerEvents(created, core);
        // Module, die vor der Initialisierung registriert wurden, sofort bauen.
        if (!ASSETS.modules().isEmpty()) rebuildSoon();
    }

    /**
     * A pack status from the client. Only statuses for Core's own id change Core's {@link PackState}; statuses of other
     * plugins' packs (or of {@code server.properties resource-pack}) are ignored. A status without id (servers before
     * 1.20.3) counts as Core's. Server thread.
     *
     * @return true when the status was Core's
     */
    static boolean status(Player player, UUID packId, PlayerResourcePackStatusEvent.Status status) {
        if (packId != null && !packId.equals(PACK_ID)) return false;
        PackState state = map(status);
        setState(player, state);
        if (status == PlayerResourcePackStatusEvent.Status.DECLINED && settings != null && !settings.required()) {
            declines++;
            var lang = Vystorm.vystorm_core.lang.Localization.get().core();
            Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(player, lang.component(player, "qol.chest-choice")
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vsettings vystorm_core:pack-menus")));
        } else if (state == PackState.FAILED || state == PackState.DECLINED) notifyProblem(player, status);
        return true;
    }

    /**
     * The admin's log line when a player's client did not apply the pack (0.65.1): who, which status, which URL, what
     * that player gets instead and the likely reason.
     */
    static String problemLine(String player, String status, String url) {
        String why = switch (status) {
            case "DECLINED" -> "the player declined it";
            case "FAILED_RELOAD" -> "the client downloaded it but could not load it (usually a client version this Core does not support yet; the client log names the file)";
            case "FAILED_DOWNLOAD", "INVALID_URL" -> "the client could not download it; check that this URL is reachable from outside the server"
                    + " (open http.port, or set http.public-host or public-url in resource-pack.yml)";
            default -> "the client did not apply it";
        };
        return "[ResourcePacks] " + player + ": " + status + " for " + (url == null || url.isBlank() ? "(no URL)" : url) + ": " + why
                + ". This player gets chest menus instead of screens and no HUD window until the pack loads.";
    }

    static int declines;
    private static final java.util.Map<String, Long> lastWarning = new java.util.HashMap<>();

    private static void notifyProblem(Player player, PlayerResourcePackStatusEvent.Status status) {
        Published current = published;
        String url = url(endpoint(player), current == null ? null : current.sha1(), serverIp()).orElse("");
        String cause = status.name() + "|" + url;
        long now = System.currentTimeMillis();
        if (now - lastWarning.getOrDefault(cause, 0L) >= 60_000) {
            lastWarning.put(cause, now);
            logger().warning(problemLine(player.getName(), status.name(), url));
        }
        Settings s = settings;
        if (s == null || s.required()) return; // required: der Client wird ohnehin getrennt
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        String reason = status == PlayerResourcePackStatusEvent.Status.DECLINED ? lang.plain(player, "pack.declined")
                : lang.plain(player, "pack.failed", "status", status.name().toLowerCase(Locale.ROOT));
        lang.send(player, "pack.problem", "reason", reason);
    }

    /**
     * Beendet HTTP-Server und Listener und setzt den Laufzeitzustand zurück; ein erneutes Enable lädt die Konfiguration neu.
     * Core-intern (wird in {@code onDisable} aufgerufen); registrierte Assets bleiben erhalten.
     */
    public static synchronized void shutdown() {
        declines = 0;
        lastWarning.clear();
        if (gameListener != null) gameListener.close();
        gameListener = null;
        activeMode = "off";
        requestedMode = "game-port";
        HttpServer server = http;
        http = null;
        if (server != null) server.stop(0);
        Listener registered = listener;
        listener = null;
        if (registered != null) HandlerList.unregisterAll(registered);
        for (CompletableFuture<PackState> future : WAITING.values()) future.complete(PackState.FAILED);
        WAITING.clear();
        STATES.clear();
        SENT_HASH.clear();
        REMOVALS.clear();
        REORDERS.clear();
        PackAsk.stop();
        SOURCES.clear();
        merge = Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings.OFF;
        lastMerge = null;
        exclusive = false;
        clientCheck = true;
        SKIPPED.clear();
        builtModules = List.of();
        included = new PackInclude.Result(Map.of(), List.of());
        published = null;
        conflicts = List.of();
        settings = null;
        REBUILD_QUEUED.set(false);
        HTTP_TRIED.set(false);
        LIFECYCLE.set(false);
    }

    /** Nur für Tests: setzt Einstellungen ohne Dateizugriff. */
    static void configureForTest(Settings s) { settings = s; activeMode = "own-port"; }

    /** Nur für Tests: {@code client-check} ohne Dateizugriff. */
    static void clientCheckForTest(boolean on) { clientCheck = on; }

    /** Nur für Tests: {@code exclusive} ohne Dateizugriff. */
    static void exclusiveForTest(boolean on) { exclusive = on; }

    /** Nur für Tests: merge-Einstellungen ohne Dateizugriff (0.74.0). */
    static void mergeForTest(Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings m) { merge = m; }
}
