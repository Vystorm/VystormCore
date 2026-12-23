package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

/** 0.73.1: Core adds its pack beside other server packs, re-adds it after a foreign "remove all", include folder. */
class PackStackTest {
    private static final ResourcePacks.Settings SETTINGS = new ResourcePacks.Settings(true, true, false, "p", 69, "", true, "0.0.0.0", 8165, "pack.example.net");

    @AfterEach
    void reset() { ResourcePacks.shutdown(); }

    private static PackBuilder.Built build(String content) throws Exception {
        AssetRegistry registry = new AssetRegistry();
        registry.register(mock(Plugin.class), "m", List.of("ns"), Map.of("assets/ns/a.json", content.getBytes(StandardCharsets.UTF_8)), 1);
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

    /** Core plugin mock whose logger records every line. */
    private static Plugin core(List<LogRecord> log) {
        Plugin core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { log.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        when(core.getLogger()).thenReturn(logger);
        when(core.isEnabled()).thenReturn(true);
        return core;
    }

    private interface Body { void run(Player player, BukkitScheduler scheduler, List<LogRecord> log) throws Exception; }

    private static void withServer(Body body) throws Exception {
        Player player = player();
        List<LogRecord> log = new ArrayList<>();
        Plugin core = core(log);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class); MockedStatic<main> mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> List.of(player));
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            ResourcePacks.configureForTest(SETTINGS);
            body.run(player, scheduler, log);
        }
    }

    @Test
    void givenStackedMode_whenPackSent_thenAddedUnderOwnIdAndNothingCleared() throws Exception {
        withServer((player, scheduler, log) -> {
            PackBuilder.Built built = build("A");
            assertTrue(ResourcePacks.publish(built, 1));
            verify(player).addResourcePack(eq(ResourcePacks.packId()), anyString(), eq(java.util.HexFormat.of().parseHex(built.sha1())), anyString(), eq(false));
            verify(player, never()).setResourcePack(any(UUID.class), anyString(), any(byte[].class), any(net.kyori.adventure.text.Component.class), anyBoolean());
            verify(player, never()).setResourcePack(any(UUID.class), anyString(), any(byte[].class), anyString(), anyBoolean());
            verify(player, never()).removeResourcePacks();
            verify(player, never()).removeResourcePack(any());
        });
    }

    @Test
    void givenNewHash_whenRepublished_thenOnlyOwnIdIsPushedAgain() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.publish(build("A"), 1);
            PackBuilder.Built second = build("B");
            ResourcePacks.publish(second, 2);
            verify(player, times(2)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
            verify(player).addResourcePack(eq(ResourcePacks.packId()), contains(second.sha1()), any(byte[].class), anyString(), anyBoolean());
            verify(player, never()).removeResourcePacks();
            verify(player, never()).setResourcePack(any(UUID.class), anyString(), any(byte[].class), any(net.kyori.adventure.text.Component.class), anyBoolean());
        });
    }

    @Test
    void givenExclusive_whenPackSent_thenOldSetCallRemovesOthers() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.exclusiveForTest(true);
            ResourcePacks.publish(build("A"), 1);
            verify(player).setResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), any(net.kyori.adventure.text.Component.class), eq(false));
            verify(player, never()).addResourcePack(any(UUID.class), anyString(), any(byte[].class), anyString(), anyBoolean());
            assertTrue(ResourcePacks.exclusive());
            assertEquals("ignored", ResourcePacks.removedByOther(player, true), "exclusive: Core does not fight removals");
        });
    }

    @Test
    void givenForeignPackStatus_whenReceived_thenCoreStateUnchanged() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.publish(build("A"), 1);
            assertEquals(PackState.DOWNLOADING, ResourcePacks.state(player));
            UUID foreign = UUID.randomUUID();
            assertFalse(ResourcePacks.status(player, foreign, Status.SUCCESSFULLY_LOADED));
            assertEquals(PackState.DOWNLOADING, ResourcePacks.state(player), "a foreign LOADED must not mark Core's pack loaded");
            assertTrue(ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED));
            assertEquals(PackState.LOADED, ResourcePacks.state(player));
            for (Status s : new Status[] {Status.DECLINED, Status.FAILED_DOWNLOAD, Status.FAILED_RELOAD, Status.DISCARDED, Status.INVALID_URL}) {
                assertFalse(ResourcePacks.status(player, foreign, s));
                assertEquals(PackState.LOADED, ResourcePacks.state(player), "foreign " + s + " must not fail Core's pack");
            }
        });
    }

    @Test
    void givenForeignRemoveAll_whenRepeated_thenReaddedTwiceThenOneWarning() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.publish(build("A"), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);
            List<Runnable> later = new ArrayList<>();
            when(scheduler.runTaskLater(any(Plugin.class), any(Runnable.class), anyLong())).thenAnswer(i -> { later.add(i.getArgument(1)); return null; });

            assertEquals("readd", ResourcePacks.removedByOther(player, true));
            assertEquals(PackState.NOT_SENT, ResourcePacks.state(player));
            later.removeFirst().run();
            verify(player, times(2)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);

            assertEquals("readd", ResourcePacks.removedByOther(player, false));
            later.removeFirst().run();
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);

            assertEquals("gave-up", ResourcePacks.removedByOther(player, true));
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED); // e.g. ensurePack later
            assertEquals("gave-up", ResourcePacks.removedByOther(player, true));
            assertTrue(later.isEmpty(), "no re-add after the limit");
            verify(player, times(3)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
            long warnings = log.stream().filter(r -> r.getLevel() == java.util.logging.Level.WARNING && r.getMessage().contains("stops adding")).count();
            assertEquals(1, warnings, "exactly one warning line");
            assertEquals(PackState.NOT_SENT, ResourcePacks.state(player));
        });
    }

    @Test
    void givenDeclinedOrNeverSent_whenRemovedByOther_thenIgnored() throws Exception {
        withServer((player, scheduler, log) -> {
            assertEquals("ignored", ResourcePacks.removedByOther(player, true));
            ResourcePacks.publish(build("A"), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.DECLINED);
            assertEquals(1, ResourcePacks.declines);
            assertTrue(log.stream().noneMatch(r -> r.getLevel().equals(java.util.logging.Level.WARNING) && r.getMessage().contains("DECLINED")));
            assertEquals("ignored", ResourcePacks.removedByOther(player, true));
            verify(scheduler, never()).runTaskLater(any(Plugin.class), any(Runnable.class), anyLong());
        });
    }

    @Test
    void gaveUpLineNamesSituationAndFix() {
        String line = ResourcePacks.gaveUpLine("Alex", "removed all server resource packs");
        assertTrue(line.contains("Alex") && line.contains("addResourcePack") && line.contains("include/") && line.contains("exclusive"));
    }

    // Stand-ins with the simple class names of the server's packets.
    record ClientboundResourcePackPopPacket(Optional<UUID> id) {}
    record ClientboundBundlePacket(Iterable<Object> subPackets) {}
    record ClientboundResourcePackPushPacket(UUID id) {}

    @Test
    void classifyTellsRemoveAllOwnAndOthersApart() {
        UUID own = ResourcePacks.packId();
        assertEquals(PackWatch.Removal.ALL, PackWatch.classify(new ClientboundResourcePackPopPacket(Optional.empty()), own));
        assertEquals(PackWatch.Removal.OWN, PackWatch.classify(new ClientboundResourcePackPopPacket(Optional.of(own)), own));
        assertEquals(PackWatch.Removal.NONE, PackWatch.classify(new ClientboundResourcePackPopPacket(Optional.of(UUID.randomUUID())), own));
        assertEquals(PackWatch.Removal.NONE, PackWatch.classify(new ClientboundResourcePackPushPacket(own), own));
        assertEquals(PackWatch.Removal.NONE, PackWatch.classify(null, own));
        assertEquals(PackWatch.Removal.NONE, PackWatch.classify("text", own));
        assertEquals(PackWatch.Removal.ALL, PackWatch.classify(new ClientboundBundlePacket(List.of(new ClientboundResourcePackPushPacket(own),
                new ClientboundResourcePackPopPacket(Optional.empty()))), own));
        assertEquals(PackWatch.Removal.OWN, PackWatch.classify(new ClientboundBundlePacket(List.of(new ClientboundResourcePackPopPacket(Optional.of(own)))), own));
    }

    @Test
    void attachWithoutConnectionReturnsFalse() {
        assertFalse(PackWatch.attach(player(), ResourcePacks.packId(), (id, r) -> fail()));
    }

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var e : entries.entrySet()) { zip.putNextEntry(new ZipEntry(e.getKey())); zip.write(e.getValue().getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); }
        }
        return bytes.toByteArray();
    }

    @Test
    void givenIncludeFolder_whenRead_thenAssetsTakenAndRestSkipped(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("assets/myserver/textures"));
        Files.writeString(dir.resolve("assets/myserver/textures/a.png"), "loose");
        Files.writeString(dir.resolve("pack.mcmeta"), "{}");
        Files.writeString(dir.resolve("readme.txt"), "x");
        Files.write(dir.resolve("extra.zip"), zip(Map.of("pack.mcmeta", "{}", "assets/minecraft/textures/block/stone.png", "zip",
                "assets/myserver/textures/a.png", "fromzip", "Assets/Bad.PNG", "x")));
        Files.write(dir.resolve("broken.zip"), "not a zip".getBytes(StandardCharsets.UTF_8));
        PackInclude.Result r = PackInclude.read(dir);
        assertEquals(Map.of("assets/myserver/textures/a.png", "fromzip", "assets/minecraft/textures/block/stone.png", "zip"),
                r.files().entrySet().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> new String(e.getValue(), StandardCharsets.UTF_8))));
        assertTrue(r.skipped().stream().anyMatch(s -> s.startsWith("readme.txt")), r.skipped().toString());
        assertTrue(r.skipped().stream().anyMatch(s -> s.contains("Assets/Bad.PNG")), r.skipped().toString());
        assertTrue(r.skipped().stream().noneMatch(s -> s.contains("pack.mcmeta")), "pack.mcmeta is skipped silently");
        assertTrue(PackInclude.read(dir.resolve("missing")).empty());
        assertTrue(PackInclude.allowed("vystorm_26_3/assets/minecraft/shaders/core/text.vsh"));
        assertFalse(PackInclude.allowed("assets/x"));
        assertFalse(PackInclude.allowed("data/x/y.json"));
    }

    @Test
    void givenIncludeAndModuleWithSamePath_whenBuilt_thenModuleWinsAndConflictListed() throws Exception {
        Plugin core = mock(Plugin.class);
        when(core.namespace()).thenReturn("vystorm_core");
        when(core.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        AssetRegistry registry = new AssetRegistry();
        registry.register(core, "vystorm_screens", List.of("vystorm_screens"), Map.of("assets/minecraft/shaders/core/text.vsh", "core".getBytes(StandardCharsets.UTF_8)), 0);
        PackInclude.Result include = new PackInclude.Result(Map.of("assets/minecraft/shaders/core/text.vsh", "owner".getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/textures/block/dirt.png", "d".getBytes(StandardCharsets.UTF_8)), List.of());
        List<AssetRegistry.Module> modules = new ArrayList<>(registry.modules());
        modules.add(PackInclude.module(core, include));
        PackBuilder.Built built = PackBuilder.build(modules, 88, "x");
        assertEquals(List.of("assets/minecraft/shaders/core/text.vsh: include-folder → vystorm_screens"), built.conflicts());
        assertEquals(List.of("assets/minecraft/shaders/core/text.vsh (vystorm_screens)", "assets/minecraft/textures/block/dirt.png (include-folder)"),
                ResourcePacks.minecraftFiles(modules));
        assertNull(PackInclude.module(core, new PackInclude.Result(Map.of(), List.of())));
    }

    @Test
    void coreScreenModuleMinecraftFilesAreTheDocumentedOnes() {
        AssetRegistry registry = new AssetRegistry();
        registry.register(mock(Plugin.class), Vystorm.vystorm_core.screen.internal.ScreenShader.MODULE,
                Vystorm.vystorm_core.screen.internal.ScreenShader.NAMESPACES, Vystorm.vystorm_core.screen.internal.ScreenShader.packFiles(), 0);
        assertEquals(List.of(
                "assets/minecraft/shaders/core/text.vsh (vystorm_screens)",
                "assets/minecraft/textures/gui/sprites/boss_bar/white_background.png (vystorm_screens)",
                "assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png (vystorm_screens)",
                "vystorm_26_2/assets/minecraft/shaders/core/text.fsh (vystorm_screens)",
                "vystorm_26_3/assets/minecraft/shaders/core/text.vsh (vystorm_screens)",
                "vystorm_26_4/assets/minecraft/shaders/core/text.vsh (vystorm_screens)"), ResourcePacks.minecraftFiles(registry.modules()));
    }
}
