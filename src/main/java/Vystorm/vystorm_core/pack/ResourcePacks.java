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

    // 0.88.0: generic packs from vystorm.net when players cannot download the server's own pack (GenericPacks)
    /** {@code resource-pack.yml fallback}: "vystorm-net" (default) or "off". */
    private static volatile String fallbackMode = "vystorm-net";
    /** {@code resource-pack.yml fallback-base-url}, without a trailing slash. */
    private static volatile String fallbackBase = GenericPacks.DEFAULT_BASE;
    /**
     * Set when the server's pack URL does not work for everyone (failed self-test, or {@code fallback-everyone-after}
     * different players could not download within {@code fallback-everyone-minutes}); until a restart. Players who
     * loaded the server's own pack in this run keep it.
     */
    private static final AtomicBoolean FALLBACK_ON = new AtomicBoolean();
    /** Players switched one by one (their own FAILED_DOWNLOAD) in this run → name; kept after a quit, so a rejoin gets them again. */
    private static final Map<UUID, String> FALLBACK_PLAYERS = new ConcurrentHashMap<>();
    /** Time of each player's last FAILED_DOWNLOAD of the server's own pack (for {@code fallback-everyone-after}). */
    private static final Map<UUID, Long> FAILED_AT = new ConcurrentHashMap<>();
    /** Players who loaded the server's own pack in this run; they keep it when everyone else switches. */
    private static final java.util.Set<UUID> SERVER_PACK_OK = ConcurrentHashMap.newKeySet();
    /** {@code fallback-everyone-after} (0 = never by downloads) and {@code fallback-everyone-minutes}. */
    private static volatile int everyoneAfter = 2, everyoneMinutes = 10;
    /** Why and when everyone was switched ("" before). */
    private static volatile String fallbackReason = "";
    private static volatile long fallbackSince, selfTestAt;
    /** Short result of the last self-test for /vadmin pack ("" before one ran). */
    private static volatile String selfTestShort = "";
    private static volatile java.util.function.LongSupplier clock = System::currentTimeMillis;
    /** Players who got the generic packs instead of Core's pack, and the SHA-1s of what they got (joined). */
    private static final Map<UUID, String> FALLBACK_SENT = new ConcurrentHashMap<>();
    /** Pack ids Core pushes for generic packs (other than its own), so they are not taken for foreign packs. */
    private static final java.util.Set<UUID> OWN_IDS = ConcurrentHashMap.newKeySet();
    /** Module id of a plugin's {@code vystorm-pack/} folder → plugin name ({@link #registerGeneric}). */
    private static final Map<String, String> GENERIC_MODULES = new ConcurrentHashMap<>();
    /** The generic packs for the modules of the last build; Core's own first. */
    private static volatile List<GenericPacks.Pack> generic = List.of();
    private static volatile GenericPacks.Pack coreGeneric, chatGeneric;
    /** Last missing-content line logged for fallback players (logged again only when it changes). */
    private static volatile String lastMissing = "";
    /** Result of the last self-test, for the FAILED_DOWNLOAD line ("" before one ran). */
    private static volatile String selfTest = "";
    /** The first pack URL Core sent in this run is logged once (the real join address in game-port mode). */
    private static final AtomicBoolean FIRST_URL_LOGGED = new AtomicBoolean();

    private ResourcePacks() {}

    public static AssetRegistry assets() { ensureLifecycle(); return ASSETS; }

    /** Registriert ein Pack-Modul und plant einen Neuaufbau. */
    public static void register(Plugin owner, String module, List<String> namespaces, Map<String, byte[]> files, int priority) {
        assets().register(owner, module, namespaces, files, priority);
        rebuildSoon();
    }

    public static PackState state(Player player) { return STATES.getOrDefault(player.getUniqueId(), PackState.NOT_SENT); }

    /**
     * Pack geladen und enthält alle geforderten Module in der aktuellen Version. A player on the generic packs
     * ({@link #usesFallback}) has only the modules that have a generic pack (Core's screens and menu item, the chat look,
     * plugins' {@code vystorm-pack/} folders); other modules count as missing, so their plugins use their way without
     * the pack.
     */
    public static boolean hasRequiredAssets(Player player, AssetRequirement requirement) {
        if (state(player) != PackState.LOADED) return false;
        String sent = SENT_HASH.get(player.getUniqueId());
        if (FALLBACK_SENT.containsKey(player.getUniqueId())) {
            GenericPacks.Pack core = coreGeneric;
            if (core == null || !core.sha1().equals(sent)) return false;
            for (String module : requirement.modules()) if (!inGenericPacks(module)) return false;
            return true;
        }
        Published current = published;
        if (current == null || !current.sha1().equals(sent)) return false;
        for (String module : requirement.modules()) if (!ASSETS.hasModule(module)) return false;
        return true;
    }

    /** True when a fallback player has {@code module}: it is in one of the generic packs Core sends. */
    static boolean inGenericPacks(String module) {
        String id = module.toLowerCase(Locale.ROOT);
        for (GenericPacks.Pack pack : generic) if (pack.modules().contains(id)) return true;
        return false;
    }

    /**
     * Has a plugin's generic pack: the files in the folder {@code vystorm-pack/} of the plugin's jar (paths as in a
     * pack, e.g. {@code vystorm-pack/assets/myplugin/font/icons.json}) become a pack module of the plugin and, when
     * players cannot download the server's own pack, a fixed pack on vystorm.net
     * ({@code <fallback-base-url>/<plugin>/<version>/<sha1>.zip}, made at release with {@code packs export}). Only the
     * plugin's own namespaces, fonts and atlases are allowed; anything that depends on the server's settings must be
     * registered with {@link #register} instead. Server thread.
     *
     * @return false when the jar has no such folder or its files break the rules (logged)
     * @since 0.88.0
     */
    public static boolean registerGeneric(Plugin owner) {
        Map<String, byte[]> files;
        try {
            var location = owner.getClass().getProtectionDomain().getCodeSource().getLocation();
            files = GenericPacks.folder(java.nio.file.Path.of(location.toURI()));
        } catch (IOException | java.net.URISyntaxException | RuntimeException failure) {
            logger().warning("[ResourcePacks] " + owner.getName() + ": the vystorm-pack folder of its jar could not be read: " + failure);
            return false;
        }
        if (files.isEmpty()) return false;
        List<String> problems = GenericPacks.problems(files);
        if (!problems.isEmpty()) {
            logger().warning("[ResourcePacks] " + owner.getName() + ": its generic pack is not used: " + problems);
            return false;
        }
        String module = GenericPacks.moduleOf(owner.getName());
        register(owner, module, GenericPacks.namespaces(files), files, 0);
        GENERIC_MODULES.put(module, owner.getName());
        return true;
    }

    /**
     * True when this player got the generic packs from vystorm.net instead of the server's own pack (see
     * {@code resource-pack.yml fallback}). Such a player has only the modules with a generic pack
     * ({@link #hasRequiredAssets} tells which). @since 0.88.0
     */
    public static boolean usesFallback(Player player) { return FALLBACK_SENT.containsKey(player.getUniqueId()); }

    /**
     * True after Core switched to the generic packs for everyone who has not loaded the server's own pack (the self-test
     * failed, or {@code fallback-everyone-after} players could not download it); a single player's FAILED_DOWNLOAD only
     * switches that player ({@link #usesFallback}). @since 0.88.0
     */
    public static boolean fallbackActive() { return FALLBACK_ON.get(); }

    /** Whether this player is to get the generic packs: switched himself, or everyone switched and he never loaded the server's pack. */
    static boolean fallbackFor(UUID id) {
        return fallbackAllowed() && (FALLBACK_PLAYERS.containsKey(id) || (FALLBACK_ON.get() && !SERVER_PACK_OK.contains(id)));
    }

    /** For /vadmin pack: off (setting), not-used (public-url or Core does not serve), ready, players (one by one) or everyone. */
    static String fallbackState() {
        if (!fallbackMode.equals("vystorm-net")) return "off";
        if (!fallbackAllowed()) return "not-used";
        if (FALLBACK_ON.get()) return "everyone";
        return FALLBACK_PLAYERS.isEmpty() ? "ready" : "players";
    }

    /** Names of the players switched one by one in this run (sorted). */
    static List<String> fallbackPlayers() { return FALLBACK_PLAYERS.values().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(); }

    static String fallbackReason() { return fallbackReason; }
    static long fallbackSince() { return fallbackSince; }
    static String fallbackBaseUrl() { return fallbackBase; }
    static String fallbackModeSetting() { return fallbackMode; }
    static String hostingMode() { return activeMode; }
    static int[] everyoneRuleNow() { return new int[]{everyoneAfter, everyoneMinutes}; }
    /** Players who loaded the server's own pack in this run. */
    static int serverPackPlayers() { return SERVER_PACK_OK.size(); }
    /** "passed ..." / "failed ..." of the last self-test, "" before one ran. */
    static String selfTestLine() { return selfTestShort; }
    static long selfTestAt() { return selfTestAt; }
    /** What fallback players do without (the modules of the last build without a generic pack). */
    static List<String> missingForFallbackNow() { return missingForFallback(builtModules, GENERIC_MODULES.keySet()); }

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
        String expected = expectedHash(id);
        boolean currentHash = expected != null && expected.equals(SENT_HASH.get(id));
        if (current == PackState.LOADED && currentHash) return CompletableFuture.completedFuture(current);
        CompletableFuture<PackState> future = WAITING.computeIfAbsent(id, key -> new CompletableFuture<>());
        // Download mit aktuellem Hash läuft bereits: nicht erneut senden (sonst doppelter Prompt).
        if (current == PackState.DOWNLOADING && currentHash) return future;
        if (!send(player)) { WAITING.remove(id);future.complete(PackState.FAILED); }
        return future;
    }

    /** The SHA-1 the player should have: Core's generic pack for fallback players, else the published pack. */
    private static String expectedHash(UUID id) {
        if (FALLBACK_SENT.containsKey(id)) { GenericPacks.Pack core = coreGeneric; return core == null ? null : core.sha1(); }
        Published pack = published;
        return pack == null ? null : pack.sha1();
    }

    /**
     * Sends the pack again even when Core thinks the player has it (a player whose client lost it, a broken download).
     * The result ends in LOADED, DECLINED or FAILED like {@link #ensurePack}. Server thread. @since 0.88.0
     */
    public static CompletionStage<PackState> resend(Player player) {
        UUID id = player.getUniqueId();
        if (state(player) == PackState.DOWNLOADING) return ensurePack(player);
        SENT_HASH.remove(id);
        STATES.remove(id);
        return ensurePack(player);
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

    /** The resource-pack format of {@code player}'s client, or -1 when it cannot be told. @since 0.90.0 */
    public static int clientFormat(Player player) {
        try {
            PackClients.Client client = PackClients.of(player);
            return client == null ? -1 : client.format();
        } catch (RuntimeException | LinkageError unknown) {
            return -1;
        }
    }

    /** The running server's resource-pack format, or -1 when unknown. @since 0.90.0 */
    public static int serverFormat() {
        try {
            int format = ServerPackFormat.resourceMajor();
            return format > 0 ? format : -1;
        } catch (RuntimeException | LinkageError unknown) {
            return -1;
        }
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
        Component prompt = DEFAULT_PROMPTS.contains(s.prompt().trim())
                ? Vystorm.vystorm_core.lang.Localization.get().core().component(player, "pack.prompt") : Component.text(s.prompt());
        // 0.88.0: the server's pack URL does not work for players: the generic packs from vystorm.net
        if (fallbackFor(player.getUniqueId())) return sendFallback(player, s, prompt);
        if (unreachableForRemoteClients(s, serverIp)) {
            var address = player.getAddress();
            if (address == null || address.getAddress() == null || !address.getAddress().isLoopbackAddress()) return false;
        }
        Optional<String> url = url(s, current.sha1(), serverIp);
        if (url.isEmpty()) return false;
        FALLBACK_SENT.remove(player.getUniqueId());
        SENT_HASH.put(player.getUniqueId(), current.sha1());
        setState(player, PackState.DOWNLOADING);
        if (FIRST_URL_LOGGED.compareAndSet(false, true))
            logger().info("[ResourcePacks] First pack sent in this run: " + url.get() + " (to " + player.getName()
                    + "; in game-port mode the host is the address the player joined with)");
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

    /**
     * Whether the fallback may be used now: {@code fallback: vystorm-net} and Core serves its pack itself (game-port or
     * own-port). With {@code public-url} the owner hosts the pack and it always wins.
     */
    static boolean fallbackAllowed() {
        Settings s = settings;
        return fallbackMode.equals("vystorm-net") && servesItself(s) && (activeMode.equals("game-port") || activeMode.equals("own-port"))
                && !generic.isEmpty();
    }

    /** Switches to the generic packs for this run (once; one console line with the reason and what fallback players miss). */
    static boolean activateFallback(String reason) {
        if (!fallbackAllowed() || !FALLBACK_ON.compareAndSet(false, true)) return false;
        fallbackReason = reason;
        fallbackSince = clock.getAsLong();
        logger().warning("[ResourcePacks] Fallback active: players who have not loaded this server's pack now get the generic Vystorm packs from " + fallbackBase
                + " instead of this server's pack (" + reason + "). To host the full pack yourself, upload"
                + " plugins/vystorm_core/resource-pack/vystorm-pack.zip and set public-url in resource-pack.yml; fallback: off switches this off.");
        logMissing(true);
        return true;
    }

    /** Logs which pack content fallback players do not have (when it changed, or {@code always}). */
    private static void logMissing(boolean always) {
        List<String> missing = missingForFallback(builtModules, GENERIC_MODULES.keySet());
        String line = missing.isEmpty() ? "" : "[ResourcePacks] Not in the generic packs, so fallback players do without it (their plugins use"
                + " their way without the pack): " + String.join(", ", missing);
        if (!always && line.equals(lastMissing)) return;
        lastMissing = line;
        if (!line.isEmpty()) logger().warning(line);
    }

    /** Modules of the build that have no generic pack: {@code id (owner)}, sorted; merged foreign packs as one line. */
    static List<String> missingForFallback(List<AssetRegistry.Module> modules, java.util.Set<String> genericModules) {
        List<String> out = new java.util.ArrayList<>();
        for (AssetRegistry.Module m : modules) {
            if (GenericPacks.CORE_MODULES.contains(m.id()) || m.id().equals(GenericPacks.CHAT_MODULE) || genericModules.contains(m.id())) continue;
            String what = m.id().equals(PackInclude.MODULE) ? "the resource-pack/include folder" : m.id().startsWith("content-") ? "custom items and models" : "";
            out.add(m.id() + " (" + (m.owner() == null ? "?" : m.owner().getName()) + (what.isEmpty() ? "" : ", " + what) + ")");
        }
        if (lastMerge != null) out.add("other packs merged into Core's pack (they stay separate packs of their own)");
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * The generic packs for the given modules (server-independent): Core's own, the chat look when that module is
     * registered, and every plugin's {@code vystorm-pack/} module. Worker thread.
     */
    static List<GenericPacks.Pack> genericPacks(String coreVersion, List<AssetRegistry.Module> modules, Map<String, String> genericModules,
                                                java.util.function.Function<String, String> pluginVersion) {
        List<GenericPacks.Pack> out = new java.util.ArrayList<>();
        GenericPacks.Pack core = coreGeneric;
        if (core == null || !core.version().equals(coreVersion)) {
            try {
                core = GenericPacks.build(GenericPacks.CORE, coreVersion, GenericPacks.coreFiles(ResourcePacks.class.getClassLoader(), false), GenericPacks.CORE_MODULES);
                chatGeneric = GenericPacks.build(GenericPacks.CORE_CHAT, coreVersion, GenericPacks.coreFiles(ResourcePacks.class.getClassLoader(), true), List.of(GenericPacks.CHAT_MODULE));
            } catch (ReflectiveOperationException | RuntimeException failure) {
                logger().log(Level.WARNING, "[ResourcePacks] Core's generic pack could not be built; no fallback", failure);
                return List.of();
            }
            coreGeneric = core;
        }
        out.add(core);
        GenericPacks.Pack chat = chatGeneric;
        for (AssetRegistry.Module m : modules) {
            if (m.id().equals(GenericPacks.CHAT_MODULE) && chat != null) out.add(chat);
            String plugin = genericModules.get(m.id());
            if (plugin != null) out.add(GenericPacks.build(plugin, pluginVersion.apply(plugin), m.files(), List.of(m.id())));
        }
        return List.copyOf(out);
    }

    /**
     * Sends the generic packs: Core's under Core's pack id (its status is the player's {@link PackState}), the others
     * under their own ids, URLs {@code <fallback-base-url>/<plugin>/<version>/<sha1>.zip}. Skipped when the player
     * already has exactly these packs. Server thread.
     */
    private static boolean sendFallback(Player player, Settings s, Component prompt) {
        List<GenericPacks.Pack> packs = generic;
        if (packs.isEmpty()) return false;
        UUID id = player.getUniqueId();
        StringBuilder signature = new StringBuilder();
        for (GenericPacks.Pack pack : packs) signature.append(pack.sha1()).append(' ');
        String sig = signature.toString();
        PackState state = state(player);
        if (sig.equals(FALLBACK_SENT.get(id)) && (state == PackState.LOADED || state == PackState.DOWNLOADING)) return true;
        FALLBACK_SENT.put(id, sig);
        SENT_HASH.put(id, packs.getFirst().sha1());
        setState(player, PackState.DOWNLOADING);
        boolean first = true;
        for (GenericPacks.Pack pack : packs) {
            UUID packId = pack.plugin().equals(GenericPacks.CORE) ? PACK_ID : pack.id();
            if (!packId.equals(PACK_ID)) OWN_IDS.add(packId);
            byte[] hash = HexFormat.of().parseHex(pack.sha1());
            String url = pack.url(fallbackBase);
            if (first && exclusive) Vystorm.vystorm_core.compat.PlatformCompat.setResourcePack(player, packId, url, hash, prompt, s.required());
            else {
                if (first) watch(player);
                Vystorm.vystorm_core.compat.PlatformCompat.addResourcePack(player, packId, url, hash, prompt, s.required());
            }
            first = false;
        }
        logger().info("[ResourcePacks] " + player.getName() + ": sent the generic packs " + packs.stream().map(p -> p.plugin() + " " + p.sha1().substring(0, 10)).toList()
                + " from " + fallbackBase);
        return true;
    }

    /**
     * Self-test after a new pack was published while Core serves it itself (0.88.0): HEAD on 127.0.0.1 and, when
     * {@code http.public-host} or {@code server-ip} is set, on that address too (3 s each, off-thread). The result is
     * logged; a failure switches to the fallback.
     */
    private static void selfTest(Plugin core, String sha1) {
        Settings s = settings;
        if (core == null || !servesItself(s) || (gameListener == null && http == null)) return; // nothing is served
        boolean game = activeMode.equals("game-port");
        if (!game && !activeMode.equals("own-port")) return;
        int port = game ? gamePort : s.port();
        String path = "/vystorm-pack-" + sha1 + ".zip";
        String localHost = !game && !isWildcard(s.bind()) ? bracketIpv6(s.bind()) : "127.0.0.1";
        String local = "http://" + localHost + ":" + port + path;
        String publicHost = s.publicHost().isBlank() ? serverIp() : s.publicHost();
        String remote = publicHost == null || publicHost.isBlank() || isWildcard(publicHost) ? null : "http://" + bracketIpv6(publicHost) + ":" + port + path;
        Thread.ofVirtual().name("vystorm-pack-selftest").start(() -> {
            String localResult = head(local);
            String remoteResult = remote == null ? null : head(remote);
            if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").now(() -> selfTestResult(local, localResult, remote, remoteResult));
        });
    }

    /** Logs the self-test and switches to the fallback when it failed. Server thread. @return the logged line */
    static String selfTestResult(String local, String localResult, String remote, String remoteResult) {
        // The public address is what players use: when it answers, the pack works, even if the local address fails
        // (hosted servers map the game port, so 127.0.0.1:<port> inside the container is refused; GPortal 2026-12-15).
        boolean ok = remote != null && "200".equals(remoteResult) || "200".equals(localResult) && remote == null;
        String line = "[ResourcePacks] Self-test: " + local + " -> " + localResult
                + (remote == null ? "; no public-host or server-ip is set, so the public address is tested by the players' downloads"
                + " (a FAILED_DOWNLOAD switches that player to the fallback)" : "; " + remote + " -> " + remoteResult);
        selfTest = ok ? "the server's self-test passed" : "the server's self-test failed";
        selfTestAt = clock.getAsLong();
        selfTestShort = (ok ? "passed: " : "failed: ") + local + " -> " + localResult + (remote == null ? "" : ", " + remote + " -> " + remoteResult);
        if (ok) logger().info(line);
        else {
            logger().warning(line);
            if (!activateFallback("self-test failed") && fallbackMode.equals("off"))
                logger().warning("[ResourcePacks] fallback is off: players will get FAILED_DOWNLOAD; set public-url or fix the port");
        }
        return line;
    }

    /** HEAD with 3 s timeouts: "200" or what went wrong. */
    static String head(String url) {
        try {
            var client = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(3)).build();
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).timeout(java.time.Duration.ofSeconds(3))
                    .method("HEAD", java.net.http.HttpRequest.BodyPublishers.noBody()).build();
            return Integer.toString(client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
        } catch (IOException | RuntimeException failure) {
            return failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "interrupted";
        }
    }

    private static void watch(Player player) {
        Plugin core = main.getPlugin();
        if (core == null) return;
        PackWatch.attach(player, PACK_ID, (id, removal) -> {
            if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").entity(player, () -> {
                Player online = Bukkit.getPlayer(id);
                if (online != null) removedByOther(online, removal == PackWatch.Removal.ALL);
            });
        }, (id, push) -> {
            if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").entity(player, () -> {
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
        if (OWN_IDS.contains(push.id())) return "own"; // 0.88.0: Core's own generic packs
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
            if (core != null && core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").entityLater(player, READD_DELAY_TICKS, () -> { if (player.isOnline()) send(player); });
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
            if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").now(() -> {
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
            if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").now(() -> done.accept(lines));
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
        if (core != null && core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").entityLater(player, READD_DELAY_TICKS, () -> {
            if (player.isOnline() && state(player) == PackState.NOT_SENT) send(player);
        });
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
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").later(20L, () -> {
            REBUILD_QUEUED.set(false);
            Settings s = settings;
            if (s == null) return;
            if (!ASSETS.modules().isEmpty() && HTTP_TRIED.compareAndSet(false, true)) startHttp(core);
            long revision = ASSETS.revision();
            List<AssetRegistry.Module> registered = ASSETS.modules();
            String coreVersion = core.getDescription().getVersion();
            Map<String, String> genericModules = Map.copyOf(GENERIC_MODULES);
            Map<String, String> pluginVersions = new java.util.HashMap<>();
            for (String plugin : genericModules.values()) {
                Plugin p = Bukkit.getPluginManager().getPlugin(plugin);
                pluginVersions.put(plugin, p == null ? "0" : p.getDescription().getVersion());
            }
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
                    // 0.88.0: the generic packs for vystorm.net fallback players (server-independent)
                    generic = genericPacks(coreVersion, registered, genericModules, pluginVersions::get);
                    File out = new File(core.getDataFolder(), "resource-pack/vystorm-pack.zip");
                    out.getParentFile().mkdirs();
                    Files.write(out.toPath(), built.zip());
                    if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").now(() -> publish(built, revision));
                } catch (IOException | RuntimeException failure) {
                    core.getLogger().log(Level.WARNING, "Resource pack could not be built", failure);
                }
            });
        });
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
        if (FALLBACK_ON.get()) logMissing(false);
        if (!changed) return true;
        selfTest(main.getPlugin(), built.sha1());
        Settings s = settings;
        java.util.function.Consumer<Player> refresh = player -> {
            // fallback players keep their generic packs unless those changed (sendFallback compares)
            boolean onFallback = fallbackFor(player.getUniqueId());
            if (!onFallback && STATES.get(player.getUniqueId()) == PackState.LOADED) setState(player, PackState.OUTDATED);
            if (s != null && s.sendOnJoin()) send(player);
        };
        Plugin core = main.getPlugin();
        // Folia: every player on his own region thread.
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() && core != null) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").eachPlayer(refresh);
        else for (Player player : Bukkit.getOnlinePlayers()) refresh.accept(player);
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
        fallbackMode = fallbackMode(yaml);
        if (!List.of("vystorm-net", "off").contains(fallbackMode)) {
            core.getLogger().warning("[ResourcePacks] resource-pack.yml: fallback '" + fallbackMode + "' is not vystorm-net or off; using vystorm-net");
            fallbackMode = "vystorm-net";
        }
        fallbackBase = fallbackBase(yaml.getString("fallback-base-url", GenericPacks.DEFAULT_BASE), core.getLogger());
        int[] rule = everyoneRule(yaml);
        everyoneAfter = rule[0];
        everyoneMinutes = rule[1];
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
        // 0.88.0: vystorm-net = when players cannot download this server's pack (a host that filters the game port), Core sends
        // fixed packs per plugin version from fallback-base-url instead; off = never. public-url always wins.
        yaml.addDefault("fallback", "vystorm-net");
        yaml.addDefault("fallback-base-url", GenericPacks.DEFAULT_BASE);
        // 0.88.0: a FAILED_DOWNLOAD switches only that player; everyone (who has not loaded this server's pack) switches when this
        // many different players fail within fallback-everyone-minutes, or when the self-test fails. 0 = only the self-test.
        yaml.addDefault("fallback-everyone-after", 2);
        yaml.addDefault("fallback-everyone-minutes", 10);
        try {
            if (yaml.getComments("fallback-everyone-after").isEmpty())
                yaml.setComments("fallback-everyone-after", List.of(
                        "A player who cannot download this server's pack gets the generic packs alone. When this many different players",
                        "fail within fallback-everyone-minutes (or the self-test at start fails), everyone who has not loaded this",
                        "server's pack gets them. 1 = the first failure switches everyone, 0 = only a failed self-test does."));
        } catch (RuntimeException | LinkageError noComments) { /* servers without YAML comments */ }
        try {
            if (yaml.getComments("fallback").isEmpty())
                yaml.setComments("fallback", List.of(
                        "vystorm-net = if players cannot download this server's pack (FAILED_DOWNLOAD, for example a host that filters",
                        "HTTP on the game port), Core sends them fixed packs per plugin version from fallback-base-url instead",
                        "(screens and HUD work; content made from this server's settings is missing and logged). off = never.",
                        "public-url always wins."));
        } catch (RuntimeException | LinkageError noComments) { /* servers without YAML comments */ }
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

    /** {@code fallback}: an unquoted off is read as boolean false by Bukkit's YAML. 0.88.0 */
    static String fallbackMode(YamlConfiguration yaml) {
        Object value = yaml.get("fallback");
        if (Boolean.FALSE.equals(value)) return "off";
        if (Boolean.TRUE.equals(value)) return "vystorm-net";
        return String.valueOf(value == null ? "vystorm-net" : value).trim().toLowerCase(Locale.ROOT);
    }

    /** {@code fallback-base-url} as http(s) URL without trailing slash; the default for anything else (logged). 0.88.0 */
    static String fallbackBase(String value, Logger log) {
        String v = value == null ? "" : value.trim();
        try {
            var uri = java.net.URI.create(v);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null && uri.getQuery() == null && uri.getFragment() == null)
                return GenericPacks.trimBase(v);
        } catch (IllegalArgumentException invalid) { /* below */ }
        if (log != null) log.warning("[ResourcePacks] resource-pack.yml: fallback-base-url '" + v + "' is not an http(s) URL; using " + GenericPacks.DEFAULT_BASE);
        return GenericPacks.DEFAULT_BASE;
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
                    if (core.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").now(() -> {
                        if (gameListener == null) return;
                        fallback(core, reason);
                        if (http != null) {
                            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "packs").eachPlayer(player -> {
                                if (state(player) == PackState.DOWNLOADING) send(player); });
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
        core.getLogger().info(modeLine(activeMode, settings, gamePort, serverIp(), fallbackMode, fallbackBase));
    }

    /**
     * The start line about pack hosting (0.88.0: the real address instead of {@code <join-host>}; the fallback setting).
     * In game-port mode the host is {@code http.public-host}, else {@code server-ip}; with neither, each player gets the
     * address he joined with, which the server only learns at the join (Core logs the first URL it sends).
     */
    static String modeLine(String mode, Settings s, int gamePort, String serverIp, String fallback, String base) {
        String address;
        if (mode.equals("game-port")) {
            String host = s == null ? "" : s.publicHost().isBlank() ? (serverIp == null || isWildcard(serverIp) ? "" : serverIp) : s.publicHost();
            address = host.isBlank() ? "on the game port " + gamePort + " under the address each player joins with (http://<that address>:" + gamePort
                    + "/vystorm-pack-<sha1>.zip; the first one sent is logged)"
                    : "http://" + bracketIpv6(host) + ":" + gamePort + "/vystorm-pack-<sha1>.zip";
        } else address = url(s, "<sha1>", serverIp).orElse("(no URL)");
        String tail = !mode.equals("game-port") && !mode.equals("own-port") ? ""
                : fallback.equals("vystorm-net") ? "; if players cannot download it, Core sends the generic packs from " + base + " (fallback: vystorm-net)"
                : "; fallback: off";
        return "[ResourcePacks] Pack hosting " + mode + " " + address + tail;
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
                FALLBACK_SENT.remove(id);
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
        if (packId != null && !packId.equals(PACK_ID)) {
            if (OWN_IDS.contains(packId)) genericStatus(player, packId, status);
            return false;
        }
        // 0.88.0: the server's own pack could not be downloaded: switch to the generic packs and retry at once
        if ((status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD || status == PlayerResourcePackStatusEvent.Status.INVALID_URL)
                && !usesFallback(player) && retryWithFallback(player, status)) return true;
        PackState state = map(status);
        if (state == PackState.LOADED && !usesFallback(player)) SERVER_PACK_OK.add(player.getUniqueId());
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
     * A FAILED_DOWNLOAD of the server's own pack while the fallback may be used: logs the problem with the reason,
     * switches to the fallback (if not yet) and sends this player the generic packs without a relog. Server thread.
     */
    private static boolean retryWithFallback(Player player, PlayerResourcePackStatusEvent.Status status) {
        if (!fallbackAllowed()) return false;
        Settings s = settings;
        if (s == null) return false;
        Published current = published;
        String url = url(endpoint(player), current == null ? null : current.sha1(), serverIp()).orElse("");
        UUID id = player.getUniqueId();
        long now = clock.getAsLong();
        FAILED_AT.put(id, now);
        FALLBACK_PLAYERS.put(id, player.getName());
        SERVER_PACK_OK.remove(id);
        int failed = recentFailures(FAILED_AT, now, everyoneMinutes);
        boolean everyone = FALLBACK_ON.get() || switchesEveryone(failed, everyoneAfter);
        logger().warning(problemLine(player.getName(), status.name(), url, everyone ? "switch" : "switch-one"));
        if (!FALLBACK_ON.get() && everyone)
            activateFallback(failed + " players could not download " + (url.isBlank() ? "the pack" : url) + " within " + everyoneMinutes + " minutes");
        Component prompt = DEFAULT_PROMPTS.contains(s.prompt().trim())
                ? Vystorm.vystorm_core.lang.Localization.get().core().component(player, "pack.prompt") : Component.text(s.prompt());
        return sendFallback(player, s, prompt);
    }

    /** Different players whose last FAILED_DOWNLOAD is at most {@code minutes} old; older entries are dropped. */
    static int recentFailures(Map<UUID, Long> failedAt, long now, int minutes) {
        long window = minutes * 60_000L;
        failedAt.values().removeIf(t -> now - t > window);
        return failedAt.size();
    }

    /** Whether {@code failedPlayers} switch everyone: {@code after} 0 = never (only a failed self-test does), 1 = the first one. */
    static boolean switchesEveryone(int failedPlayers, int after) { return after > 0 && failedPlayers >= after; }

    /** {@code fallback-everyone-after} (0..1000, default 2) and {@code fallback-everyone-minutes} (1..1440, default 10). */
    static int[] everyoneRule(YamlConfiguration yaml) {
        int after = Math.max(0, Math.min(1000, yaml.getInt("fallback-everyone-after", 2)));
        int minutes = Math.max(1, Math.min(1440, yaml.getInt("fallback-everyone-minutes", 10)));
        return new int[]{after, minutes};
    }

    /** Status of one of the generic packs other than Core's: a failure is logged (once a minute per pack). */
    private static void genericStatus(Player player, UUID packId, PlayerResourcePackStatusEvent.Status status) {
        if (map(status) != PackState.FAILED) return;
        for (GenericPacks.Pack pack : generic) {
            if (!pack.id().equals(packId)) continue;
            String cause = status.name() + "|" + pack.sha1();
            long now = System.currentTimeMillis();
            if (now - lastWarning.getOrDefault(cause, 0L) < 60_000) return;
            lastWarning.put(cause, now);
            logger().warning(problemLine(player.getName(), status.name(), pack.url(fallbackBase), "fallback"));
        }
    }

    /**
     * The admin's log line when a player's client did not apply the pack (0.65.1): who, which status, which URL, what
     * that player gets instead and the likely reason.
     */
    static String problemLine(String player, String status, String url) { return problemLine(player, status, url, "own-port"); }

    /**
     * {@link #problemLine(String, String, String)} for the way the pack was served (0.88.0): {@code game-port},
     * {@code own-port}, {@code external} (public-url), {@code fallback} (a generic pack from vystorm.net) or
     * {@code switch} (game-port or own-port, and Core now switches to the fallback).
     */
    static String problemLine(String player, String status, String url, String how) {
        String download = switch (how) {
            case "switch", "switch-one" -> "the player could not download it, although the server serves it itself (" + (selfTest.isBlank() ? "no self-test yet" : selfTest)
                    + "): your host probably filters HTTP on " + (activeMode.equals("game-port") ? "the game port" : "http.port")
                    + (how.equals("switch")
                    ? ". Core now sends this player and everyone after who has not loaded this server's pack the generic packs from " + fallbackBase
                    : ". Core now sends only this player the generic packs from " + fallbackBase + "; everyone switches when "
                    + (everyoneAfter == 0 ? "the self-test fails (fallback-everyone-after: 0)" : everyoneAfter + " players fail within " + everyoneMinutes + " minutes (fallback-everyone-after)"))
                    + " (resource-pack.yml fallback: vystorm-net); to host the full pack yourself set public-url";
            case "game-port" -> "the player could not download it from the game port; your host probably filters HTTP there."
                    + " Set public-url in resource-pack.yml (upload resource-pack/vystorm-pack.zip there), use http.mode: own-port with an open http.port,"
                    + " or fallback: vystorm-net";
            case "external" -> "the client could not download it from public-url; check that the URL works and serves the current resource-pack/vystorm-pack.zip";
            case "fallback" -> "the client could not download the generic pack from " + fallbackBase
                    + " (that address is blocked for the player, or this plugin version's pack is not on it yet)";
            default -> "the client could not download it; check that this URL is reachable from outside the server"
                    + " (open http.port, or set http.public-host or public-url in resource-pack.yml)";
        };
        String why = switch (status) {
            case "DECLINED" -> "the player declined it";
            case "FAILED_RELOAD" -> "the client downloaded it but could not load it (usually a client version this Core does not support yet; the client log names the file)";
            case "FAILED_DOWNLOAD", "INVALID_URL" -> download;
            default -> "the client did not apply it";
        };
        String after = how.startsWith("switch") ? "" : ". This player gets chest menus instead of screens and no HUD window until the pack loads.";
        return "[ResourcePacks] " + player + ": " + status + " for " + (url == null || url.isBlank() ? "(no URL)" : url) + ": " + why + (after.isEmpty() ? "." : after);
    }

    static int declines;
    private static final java.util.Map<String, Long> lastWarning = new java.util.concurrent.ConcurrentHashMap<>();

    private static void notifyProblem(Player player, PlayerResourcePackStatusEvent.Status status) {
        boolean onFallback = usesFallback(player);
        GenericPacks.Pack core = coreGeneric;
        Published current = published;
        String url = onFallback && core != null ? core.url(fallbackBase)
                : url(endpoint(player), current == null ? null : current.sha1(), serverIp()).orElse("");
        String how = onFallback ? "fallback" : activeMode.equals("external") ? "external" : activeMode.equals("game-port") ? "game-port" : "own-port";
        String cause = status.name() + "|" + url;
        long now = System.currentTimeMillis();
        if (now - lastWarning.getOrDefault(cause, 0L) >= 60_000) {
            lastWarning.put(cause, now);
            logger().warning(problemLine(player.getName(), status.name(), url, how));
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
        FALLBACK_SENT.clear();
        FALLBACK_ON.set(false);
        FALLBACK_PLAYERS.clear();
        FAILED_AT.clear();
        SERVER_PACK_OK.clear();
        everyoneAfter = 2;
        everyoneMinutes = 10;
        fallbackReason = "";
        fallbackSince = 0;
        selfTestAt = 0;
        selfTestShort = "";
        clock = System::currentTimeMillis;
        FIRST_URL_LOGGED.set(false);
        OWN_IDS.clear();
        generic = List.of();
        lastMissing = "";
        selfTest = "";
        fallbackMode = "vystorm-net";
        fallbackBase = GenericPacks.DEFAULT_BASE;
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

    /** Nur für Tests: the clock for fallback-everyone-minutes (reset by {@link #shutdown}). */
    static void clockForTest(java.util.function.LongSupplier now) { clock = now; }

    /** Nur für Tests: generic packs and fallback settings without a build (0.88.0). */
    static void fallbackForTest(List<GenericPacks.Pack> packs, String mode) {
        generic = List.copyOf(packs);
        coreGeneric = packs.isEmpty() ? null : packs.getFirst();
        fallbackMode = mode;
    }

    /** Nur für Tests: {@code client-check} ohne Dateizugriff. */
    static void clientCheckForTest(boolean on) { clientCheck = on; }

    /** Nur für Tests: {@code exclusive} ohne Dateizugriff. */
    static void exclusiveForTest(boolean on) { exclusive = on; }

    /** Nur für Tests: merge-Einstellungen ohne Dateizugriff (0.74.0). */
    static void mergeForTest(Vystorm.vystorm_core.pack.internal.PackSources.MergeSettings m) { merge = m; }
}
