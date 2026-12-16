package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** 0.88.0: a FAILED_DOWNLOAD of the server's own pack switches to the generic packs from vystorm.net. */
class FallbackPackTest {
    private static final ResourcePacks.Settings OWN = new ResourcePacks.Settings(true, true, false, "p", 69, "", true, "0.0.0.0", 8165, "pack.example.net");
    private static final ResourcePacks.Settings EXTERNAL = new ResourcePacks.Settings(true, true, false, "p", 69, "https://cdn.example/p.zip", true, "0.0.0.0", 8165, "");
    private static final GenericPacks.Pack CORE = GenericPacks.build(GenericPacks.CORE, "0.88.0",
            Map.of("assets/vystorm_screens/font/screen.json", "{}".getBytes(StandardCharsets.UTF_8)), GenericPacks.CORE_MODULES);
    private static final GenericPacks.Pack PLUGIN = GenericPacks.build("MyPlugin", "1.0",
            Map.of("assets/myplugin/font/a.json", "{}".getBytes(StandardCharsets.UTF_8)), List.of("generic-myplugin"));

    @AfterEach
    void reset() { ResourcePacks.shutdown(); }

    private static PackBuilder.Built build() throws Exception {
        AssetRegistry registry = new AssetRegistry();
        registry.register(mock(Plugin.class), "m", List.of("ns"), Map.of("assets/ns/a.json", new byte[]{1}), 1);
        return PackBuilder.build(registry.modules(), 69, "x");
    }

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getPersistentDataContainer()).thenReturn(mock(org.bukkit.persistence.PersistentDataContainer.class));
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        return player;
    }

    private interface Body { void run(Player player, List<String> log) throws Exception; }

    private static void withServer(ResourcePacks.Settings settings, String mode, Body body) throws Exception {
        Player player = player();
        List<String> log = new ArrayList<>();
        Plugin core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getConfig()).thenReturn(new YamlConfiguration());
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { log.add(r.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        when(core.getLogger()).thenReturn(logger);
        when(core.isEnabled()).thenReturn(true);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class); MockedStatic<main> mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> List.of(player));
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            ResourcePacks.configureForTest(settings);
            ResourcePacks.fallbackForTest(List.of(CORE, PLUGIN), mode);
            body.run(player, log);
        }
    }

    @Test
    void givenOwnPortPack_whenPlayerFailsDownload_thenGenericPacksAtOnceForHimOnly() throws Exception {
        withServer(OWN, "vystorm-net", (player, log) -> {
            assertTrue(ResourcePacks.publish(build(), 1));
            assertFalse(ResourcePacks.fallbackActive());
            assertTrue(ResourcePacks.status(player, ResourcePacks.packId(), Status.FAILED_DOWNLOAD));
            assertFalse(ResourcePacks.fallbackActive(), "one player does not switch everyone");
            assertEquals("players", ResourcePacks.fallbackState());
            assertTrue(ResourcePacks.usesFallback(player));
            assertEquals(PackState.DOWNLOADING, ResourcePacks.state(player), "retried without relog, not FAILED");
            verify(player).addResourcePack(eq(ResourcePacks.packId()), eq(CORE.url(GenericPacks.DEFAULT_BASE)),
                    eq(java.util.HexFormat.of().parseHex(CORE.sha1())), anyString(), eq(false));
            verify(player).addResourcePack(eq(PLUGIN.id()), eq("https://vystorm.net/packs/MyPlugin/1.0/" + PLUGIN.sha1() + ".zip"),
                    any(byte[].class), anyString(), eq(false));
            assertTrue(log.stream().anyMatch(l -> l.contains("FAILED_DOWNLOAD") && l.contains("filters HTTP") && l.contains("public-url")), log.toString());
            assertTrue(log.stream().anyMatch(l -> l.contains("only this player") && l.contains("2 players")), log.toString());
            assertFalse(log.stream().anyMatch(l -> l.startsWith("[ResourcePacks] Fallback active")), log.toString());

            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);
            assertTrue(ResourcePacks.hasRequiredAssets(player, AssetRequirement.of("vystorm_screens")));
            assertTrue(ResourcePacks.hasRequiredAssets(player, AssetRequirement.of("generic-myplugin")));
            assertFalse(ResourcePacks.hasRequiredAssets(player, AssetRequirement.of("m")), "server-specific module is missing");
            assertEquals(PackState.LOADED, ResourcePacks.ensurePack(player).toCompletableFuture().getNow(null));

            // the generic plugin pack is Core's own: neither a foreign source nor Core's state
            assertEquals("own", ResourcePacks.foreignPushed(player, new PackWatch.Push(PLUGIN.id(), "u", PLUGIN.sha1(), false)));
            assertFalse(ResourcePacks.status(player, PLUGIN.id(), Status.FAILED_DOWNLOAD));
            assertEquals(PackState.LOADED, ResourcePacks.state(player));
            assertTrue(log.stream().anyMatch(l -> l.contains("generic pack from https://vystorm.net/packs")), log.toString());

            // a new pack build does not resend the same generic packs
            AssetRegistry registry = new AssetRegistry();
            registry.register(mock(Plugin.class), "m", List.of("ns"), Map.of("assets/ns/a.json", new byte[]{2}), 1);
            ResourcePacks.publish(PackBuilder.build(registry.modules(), 69, "x"), 2);
            // once the server's own pack at the first publish, once Core's generic pack; nothing more
            verify(player, times(2)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
        });
    }

    @Test
    void givenFallbackOff_whenPlayerFailsDownload_thenFailedAndNoGenericPack() throws Exception {
        withServer(OWN, "off", (player, log) -> {
            ResourcePacks.publish(build(), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            assertEquals(PackState.FAILED, ResourcePacks.state(player));
            assertFalse(ResourcePacks.fallbackActive());
            assertFalse(ResourcePacks.usesFallback(player));
            verify(player, never()).addResourcePack(eq(PLUGIN.id()), anyString(), any(byte[].class), anyString(), anyBoolean());
        });
    }

    @Test
    void givenPublicUrl_whenPlayerFailsDownload_thenPublicUrlWinsAndExternalText() throws Exception {
        withServer(EXTERNAL, "vystorm-net", (player, log) -> {
            ResourcePacks.publish(build(), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            assertEquals(PackState.FAILED, ResourcePacks.state(player));
            assertFalse(ResourcePacks.fallbackActive());
        });
    }

    @Test
    void givenSelfTestFailed_whenResult_thenFallbackActiveAndLaterJoinGetsGeneric() throws Exception {
        withServer(OWN, "vystorm-net", (player, log) -> {
            ResourcePacks.publish(build(), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);
            String line = ResourcePacks.selfTestResult("http://127.0.0.1:8165/x.zip", "ConnectException", "http://1.2.3.4:8165/x.zip", "HttpTimeoutException");
            assertTrue(line.contains("127.0.0.1:8165") && line.contains("1.2.3.4:8165"), line);
            assertTrue(ResourcePacks.fallbackActive());
            Player later = player();
            ResourcePacks.ensurePack(later);
            verify(later).addResourcePack(eq(ResourcePacks.packId()), eq(CORE.url(GenericPacks.DEFAULT_BASE)), any(byte[].class), anyString(), anyBoolean());
            assertEquals("everyone", ResourcePacks.fallbackState());
            assertTrue(ResourcePacks.selfTestLine().contains("failed"), ResourcePacks.selfTestLine());
            // the player who already loaded the server's pack keeps it, also after a rebuild
            assertFalse(ResourcePacks.usesFallback(player));
            verify(player, never()).addResourcePack(eq(ResourcePacks.packId()), eq(CORE.url(GenericPacks.DEFAULT_BASE)), any(byte[].class), anyString(), anyBoolean());
        });
    }

    @Test
    void givenLocalRefusedButPublicAnswers_whenResult_thenNoFallback() throws Exception {
        // hosted servers (GPortal) map the game port: 127.0.0.1:<port> is refused inside the container, the public address works
        withServer(OWN, "vystorm-net", (player, log) -> {
            ResourcePacks.selfTestResult("http://127.0.0.1:30785/x.zip", "ConnectException", "http://1.2.3.4:30785/x.zip", "200");
            assertFalse(ResourcePacks.fallbackActive());
            assertTrue(ResourcePacks.selfTestLine().contains("passed"), ResourcePacks.selfTestLine());
        });
    }

    @Test
    void givenLocalAnswersButPublicFails_whenResult_thenFallback() throws Exception {
        withServer(OWN, "vystorm-net", (player, log) -> {
            ResourcePacks.selfTestResult("http://127.0.0.1:8165/x.zip", "200", "http://1.2.3.4:8165/x.zip", "ConnectException");
            assertTrue(ResourcePacks.fallbackActive());
        });
    }

    @Test
    void givenSelfTestPassed_whenResult_thenNoFallback() throws Exception {
        withServer(OWN, "vystorm-net", (player, log) -> {
            String line = ResourcePacks.selfTestResult("http://127.0.0.1:8165/x.zip", "200", null, null);
            assertTrue(line.contains("tested by the players' downloads"), line);
            assertFalse(ResourcePacks.fallbackActive());
        });
    }

    @Test
    void givenSettings_whenFallbackValuesRead_thenOffBooleanAndBadUrlHandled() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("fallback: off\n");
        assertEquals("off", ResourcePacks.fallbackMode(yaml));
        yaml.loadFromString("fallback: vystorm-net\n");
        assertEquals("vystorm-net", ResourcePacks.fallbackMode(yaml));
        assertEquals("vystorm-net", ResourcePacks.fallbackMode(new YamlConfiguration()));
        assertEquals("http://127.0.0.1:8090/packs", ResourcePacks.fallbackBase("http://127.0.0.1:8090/packs/", null));
        assertEquals(GenericPacks.DEFAULT_BASE, ResourcePacks.fallbackBase("ftp://x/packs", null));
        assertEquals(GenericPacks.DEFAULT_BASE, ResourcePacks.fallbackBase("not a url", null));
    }

    @Test
    void givenModes_whenModeLine_thenRealAddressOrJoinAddressAndFallbackNote() {
        String withIp = ResourcePacks.modeLine("game-port", OWN, 40075, "", "vystorm-net", GenericPacks.DEFAULT_BASE);
        assertTrue(withIp.contains("http://pack.example.net:40075/vystorm-pack-<sha1>.zip"), withIp);
        assertTrue(withIp.contains("generic packs from https://vystorm.net/packs"), withIp);
        ResourcePacks.Settings noHost = new ResourcePacks.Settings(true, true, false, "p", 69, "", true, "0.0.0.0", 8165, "");
        String serverIp = ResourcePacks.modeLine("game-port", noHost, 40075, "203.0.113.5", "off", "");
        assertTrue(serverIp.contains("http://203.0.113.5:40075/") && serverIp.endsWith("fallback: off"), serverIp);
        String join = ResourcePacks.modeLine("game-port", noHost, 40075, "0.0.0.0", "vystorm-net", GenericPacks.DEFAULT_BASE);
        assertTrue(join.contains("address each player joins with") && !join.contains("<join-host>"), join);
        assertFalse(ResourcePacks.modeLine("external", EXTERNAL, 0, "", "vystorm-net", "").contains("generic"));
    }

    @Test
    void givenProblemLines_thenTextPerWayOfServing() {
        assertTrue(ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u", "game-port").contains("filters HTTP"));
        assertTrue(ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u", "external").contains("public-url"));
        assertTrue(ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u", "own-port").contains("open http.port"));
        assertTrue(ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u", "fallback").contains("generic pack"));
        assertEquals(ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u", "own-port"), ResourcePacks.problemLine("A", "FAILED_DOWNLOAD", "u"));
    }

    @Test
    void givenTwoPlayersFailWithinWindow_thenEveryoneSwitchesButLoadedPlayerStays() throws Exception {
        withServer(OWN, "vystorm-net", (first, log) -> {
            long[] now = {1_000_000L};
            ResourcePacks.clockForTest(() -> now[0]);
            ResourcePacks.publish(build(), 1);
            Player loaded = player();
            ResourcePacks.ensurePack(loaded);
            ResourcePacks.status(loaded, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);

            ResourcePacks.status(first, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            // the same player failing again is still one player
            ResourcePacks.status(first, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            assertFalse(ResourcePacks.fallbackActive());
            Player bystander = player();
            ResourcePacks.ensurePack(bystander);
            assertFalse(ResourcePacks.usesFallback(bystander), "others keep the server's pack while only one player failed");

            now[0] += 9 * 60_000L;
            ResourcePacks.status(bystander, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            assertTrue(ResourcePacks.fallbackActive(), "2 different players within 10 minutes");
            assertEquals("everyone", ResourcePacks.fallbackState());
            assertTrue(ResourcePacks.fallbackReason().contains("2 players"), ResourcePacks.fallbackReason());
            assertTrue(log.stream().anyMatch(l -> l.startsWith("[ResourcePacks] Fallback active")), log.toString());

            Player later = player();
            ResourcePacks.ensurePack(later);
            assertTrue(ResourcePacks.usesFallback(later), "a new player gets the generic packs");
            ResourcePacks.ensurePack(loaded);
            assertFalse(ResourcePacks.usesFallback(loaded), "a player who loaded the server's pack keeps it");
            verify(loaded, times(1)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
        });
    }

    @Test
    void givenFailuresFurtherApartThanWindow_thenOnlyPerPlayer() throws Exception {
        withServer(OWN, "vystorm-net", (first, log) -> {
            long[] now = {5_000_000L};
            ResourcePacks.clockForTest(() -> now[0]);
            ResourcePacks.publish(build(), 1);
            ResourcePacks.status(first, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            now[0] += 11 * 60_000L;
            Player second = player();
            ResourcePacks.ensurePack(second);
            ResourcePacks.status(second, ResourcePacks.packId(), Status.FAILED_DOWNLOAD);
            assertFalse(ResourcePacks.fallbackActive());
            assertTrue(ResourcePacks.usesFallback(first) && ResourcePacks.usesFallback(second));
            assertEquals(2, ResourcePacks.fallbackPlayers().size());
        });
    }

    @Test
    void givenWindowRules_thenCountAndThreshold() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        Map<UUID, Long> failed = new java.util.HashMap<>(Map.of(a, 0L, b, 600_000L, c, 700_000L));
        assertEquals(2, ResourcePacks.recentFailures(failed, 1_200_000L, 10));
        assertFalse(failed.containsKey(a), "older failures are dropped");
        assertTrue(ResourcePacks.switchesEveryone(2, 2));
        assertFalse(ResourcePacks.switchesEveryone(1, 2));
        assertTrue(ResourcePacks.switchesEveryone(1, 1), "1 = the first failure switches everyone");
        assertFalse(ResourcePacks.switchesEveryone(50, 0), "0 = never everyone (only a failed self-test)");
    }

    @Test
    void givenSettings_whenEveryoneValuesRead_thenDefaultsAndBounds() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        assertArrayEquals(new int[]{2, 10}, ResourcePacks.everyoneRule(yaml));
        yaml.loadFromString("fallback-everyone-after: 0\nfallback-everyone-minutes: 99999\n");
        assertArrayEquals(new int[]{0, 1440}, ResourcePacks.everyoneRule(yaml));
        yaml.loadFromString("fallback-everyone-after: -3\nfallback-everyone-minutes: 0\n");
        assertArrayEquals(new int[]{0, 1}, ResourcePacks.everyoneRule(yaml));
    }

    @Test
    void givenStates_whenFallbackState_thenOffNotUsedReady() throws Exception {
        withServer(OWN, "off", (p, log) -> assertEquals("off", ResourcePacks.fallbackState()));
        ResourcePacks.shutdown();
        withServer(EXTERNAL, "vystorm-net", (p, log) -> assertEquals("not-used", ResourcePacks.fallbackState()));
        ResourcePacks.shutdown();
        withServer(OWN, "vystorm-net", (p, log) -> {
            assertEquals("ready", ResourcePacks.fallbackState());
            assertEquals("", ResourcePacks.selfTestLine());
            ResourcePacks.selfTestResult("http://127.0.0.1:8165/x.zip", "200", null, null);
            assertTrue(ResourcePacks.selfTestLine().startsWith("passed"), ResourcePacks.selfTestLine());
        });
    }

    @Test
    void givenModules_whenMissingForFallback_thenServerSpecificListed() {
        Plugin owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("Owner");
        List<AssetRegistry.Module> modules = List.of(
                new AssetRegistry.Module("vystorm_screens", owner, List.of(), Map.of(), 0),
                new AssetRegistry.Module("vystorm_chat", owner, List.of(), Map.of(), 0),
                new AssetRegistry.Module("generic-myplugin", owner, List.of(), Map.of(), 0),
                new AssetRegistry.Module("content-items", owner, List.of(), Map.of(), 10),
                new AssetRegistry.Module(PackInclude.MODULE, owner, List.of(), Map.of(), 0));
        List<String> missing = ResourcePacks.missingForFallback(modules, java.util.Set.of("generic-myplugin"));
        assertEquals(2, missing.size(), missing.toString());
        assertTrue(missing.get(0).startsWith("content-items") && missing.get(0).contains("custom items"), missing.toString());
        assertTrue(missing.get(1).startsWith("include-folder"), missing.toString());
    }
}
