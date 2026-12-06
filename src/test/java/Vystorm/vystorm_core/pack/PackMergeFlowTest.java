package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.pack.internal.PackSources;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** 0.74.0: what Core does when another plugin pushes a pack (hint, fetch, keep Core's merged pack on top). */
class PackMergeFlowTest {
    private static final ResourcePacks.Settings SETTINGS = new ResourcePacks.Settings(true, true, false, "p", 88, "", true, "0.0.0.0", 8165, "pack.example.net");
    private static final PackSources.MergeSettings ON = new PackSources.MergeSettings(true, true, true, true, List.of(), Set.of(), List.of(), 1 << 20, Set.of());

    @AfterEach
    void reset() {
        ResourcePacks.shutdown();
    }

    record ClientboundResourcePackPushPacket(UUID id, String url, String hash, boolean required, Optional<Object> prompt) {}
    record ClientboundBundlePacket(Iterable<Object> subPackets) {}

    @Test
    void pushesAreReadFromPacketsAndBundles() {
        UUID id = UUID.randomUUID();
        var push = new ClientboundResourcePackPushPacket(id, "http://h/p.zip", "ab", true, Optional.empty());
        assertEquals(List.of(new PackWatch.Push(id, "http://h/p.zip", "ab", true)), PackWatch.pushes(push));
        assertEquals(1, PackWatch.pushes(new ClientboundBundlePacket(List.of("x", push))).size());
        assertTrue(PackWatch.pushes("other").isEmpty());
        assertTrue(PackWatch.pushes(null).isEmpty());
    }

    private interface Body { void run(Player player, BukkitScheduler scheduler, List<LogRecord> log) throws Exception; }

    private static void withServer(Body body) throws Exception {
        Player player = mock(Player.class);
        when(player.getPersistentDataContainer()).thenReturn(mock(org.bukkit.persistence.PersistentDataContainer.class));
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        List<LogRecord> log = new ArrayList<>();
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
    void givenNoAnswer_whenForeignPushed_thenAskedOncePerSource_andNothingFetched() throws Exception {
        withServer((player, scheduler, log) -> {
            UUID id = UUID.randomUUID();
            assertEquals("ask", ResourcePacks.foreignPushed(player, new PackWatch.Push(id, "http://h/a.zip", "", false)));
            assertEquals("ask", ResourcePacks.foreignPushed(player, new PackWatch.Push(id, "http://h/a.zip", "", false)));
            long questions = log.stream().filter(r -> r.getMessage().contains("Another resource pack was found")).count();
            assertEquals(1, questions);
            assertTrue(log.stream().anyMatch(r -> r.getMessage().contains("/vadmin pack merge push:" + id)), "the console gets the answer as a command");
            assertEquals(PackSources.Status.SEEN, ResourcePacks.SOURCES.get("push:" + id).status, "no answer: nothing fetched");
        });
    }

    @Test
    void givenMergedSourcePushedAboveCore_thenCoreRePushedTwiceAtMost() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.mergeForTest(ON);
            ResourcePacks.publish(PackBuilder.build(List.of(), 88, "x"), 1);
            ResourcePacks.status(player, ResourcePacks.packId(), Status.SUCCESSFULLY_LOADED);
            UUID id = UUID.randomUUID();
            ResourcePacks.SOURCES.pushed(player.getUniqueId(), id, "http://h/m.zip", "", false);
            var src = ResourcePacks.SOURCES.get("push:" + id);
            src.status = PackSources.Status.MERGED;
            src.zip = "z".getBytes(StandardCharsets.UTF_8);
            List<Runnable> later = new ArrayList<>();
            when(scheduler.runTaskLater(any(Plugin.class), any(Runnable.class), anyLong())).thenAnswer(i -> { later.add(i.getArgument(1)); return null; });
            var push = new PackWatch.Push(id, "http://h/m.zip", "", false);
            assertEquals("reorder", ResourcePacks.foreignPushed(player, push));
            later.removeFirst().run();
            assertEquals("reorder", ResourcePacks.foreignPushed(player, push));
            assertEquals("recorded", ResourcePacks.foreignPushed(player, push), "limit per session");
            verify(player, times(2)).addResourcePack(eq(ResourcePacks.packId()), anyString(), any(byte[].class), anyString(), anyBoolean());
        });
    }

    @Test
    void givenMergeOn_whenPerPlayerPack_thenNeverFetched() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.mergeForTest(ON);
            UUID id = UUID.randomUUID();
            ResourcePacks.SOURCES.pushed(UUID.randomUUID(), id, "http://h/one.zip", "", false);
            assertEquals("recorded", ResourcePacks.foreignPushed(player, new PackWatch.Push(id, "http://h/two.zip", "", false)));
            assertEquals(PackSources.Status.PER_PLAYER, ResourcePacks.SOURCES.get("push:" + id).status);
        });
    }

    @Test
    void mergeIntoKeepsCoreFilesAndMarksSources() throws Exception {
        withServer((player, scheduler, log) -> {
            ResourcePacks.mergeForTest(ON);
            UUID id = UUID.randomUUID();
            ResourcePacks.SOURCES.pushed(player.getUniqueId(), id, "http://h/f.zip", "", false);
            var src = ResourcePacks.SOURCES.get("push:" + id);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (var z = new java.util.zip.ZipOutputStream(bytes)) {
                for (var e : Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":34,\"description\":\"f\"}}", "assets/minecraft/shaders/core/text.vsh", "foreign",
                        "assets/f/textures/a.png", "a").entrySet()) {
                    z.putNextEntry(new java.util.zip.ZipEntry(e.getKey())); z.write(e.getValue().getBytes(StandardCharsets.UTF_8)); z.closeEntry();
                }
            }
            src.zip = bytes.toByteArray();
            src.sha1 = Vystorm.vystorm_core.pack.internal.PackFetcher.sha1(src.zip);
            src.status = PackSources.Status.READY;
            Map<String, byte[]> core = PackBuilder.files(List.of(new AssetRegistry.Module("vystorm_screens", mock(Plugin.class), List.of("vystorm_screens"),
                    Map.of("assets/minecraft/shaders/core/text.vsh", "core".getBytes(StandardCharsets.UTF_8)), 0)), 88, "Vystorm", new ArrayList<>());
            var merged = ResourcePacks.mergeInto(core, Logger.getAnonymousLogger());
            assertNotNull(merged);
            assertEquals("core", new String(merged.files().get("assets/minecraft/shaders/core/text.vsh"), StandardCharsets.UTF_8));
            assertTrue(merged.files().containsKey("assets/f/textures/a.png"));
            assertEquals(PackSources.Status.MERGED, src.status);
        });
    }
}
