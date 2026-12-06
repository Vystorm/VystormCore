package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.pack.internal.PackFetcher;
import Vystorm.vystorm_core.pack.internal.PackQuestions;
import Vystorm.vystorm_core.pack.internal.PackSources;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

/** 0.74.0: the admin is asked before another server pack is merged; answers are remembered per pack origin. */
class PackAskFlowTest {
    private static final ResourcePacks.Settings SETTINGS = new ResourcePacks.Settings(true, true, false, "p", 88, "", true, "0.0.0.0", 8165, "pack.example.net");

    @TempDir Path dir;

    @AfterEach
    void reset() {
        ResourcePacks.shutdown();
        PackAsk.answersFileForTest = null;
    }

    private interface Body { void run(Player admin, CommandSender console, List<LogRecord> log) throws Exception; }

    private void withServer(PackQuestions.Policy policy, Body body) throws Exception {
        Player admin = mock(Player.class);
        when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
        when(admin.getName()).thenReturn("Alex");
        when(admin.isOnline()).thenReturn(true);
        when(admin.isOp()).thenReturn(true);
        CommandSender console = mock(CommandSender.class);
        List<LogRecord> log = new ArrayList<>();
        Plugin core = mock(Plugin.class);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { log.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        when(core.getLogger()).thenReturn(logger);
        when(core.isEnabled()).thenReturn(true);
        when(core.getDataFolder()).thenReturn(dir.toFile());
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class); MockedStatic<main> mainMock = mockStatic(main.class)) {
            mainMock.when(main::getPlugin).thenReturn(core);
            bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> List.of(admin));
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            ResourcePacks.configureForTest(SETTINGS);
            ResourcePacks.mergeForTest(new PackSources.MergeSettings(policy, true, true, true, List.of(), Set.of(), List.of(), 1 << 20, Set.of()));
            PackAsk.answersFileForTest = dir.resolve("answers.yml");
            body.run(admin, console, log);
        }
    }

    private static byte[] zip(Map<String, String> files) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var z = new java.util.zip.ZipOutputStream(bytes)) {
            for (var e : files.entrySet()) { z.putNextEntry(new java.util.zip.ZipEntry(e.getKey())); z.write(e.getValue().getBytes(StandardCharsets.UTF_8)); z.closeEntry(); }
        }
        return bytes.toByteArray();
    }

    private static PackSources.Source readyServerPack(String url) throws Exception {
        ResourcePacks.SOURCES.serverProperties(url, "", false);
        var s = ResourcePacks.SOURCES.get("server.properties");
        s.zip = zip(Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":34,\"description\":\"f\"}}", "assets/f/textures/a.png", "a"));
        s.sha1 = PackFetcher.sha1(s.zip);
        s.status = PackSources.Status.READY;
        return s;
    }

    private static Map<String, byte[]> coreFiles() {
        return PackBuilder.files(List.of(new AssetRegistry.Module("vystorm_screens", mock(Plugin.class), List.of("vystorm_screens"),
                Map.of("assets/vystorm_screens/x.png", "core".getBytes(StandardCharsets.UTF_8)), 0)), 88, "Vystorm", new ArrayList<>());
    }

    private static String text(List<Component> sent) {
        StringBuilder out = new StringBuilder();
        for (Component c : sent) out.append(PlainTextComponentSerializer.plainText().serialize(c)).append('\n');
        return out.toString();
    }

    @Test void givenDeferredPackWhenAnswersReloadThenSnoozeSurvives() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            var source = readyServerPack("http://h/foreign.zip");
            assertTrue(PackAsk.later(console, source.key));
            var file = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(PackAsk.answersFile().toFile());
            var entry = file.getMapList("snoozes").getFirst();
            assertEquals(source.key, entry.get("key"));
            assertTrue(((Number) entry.get("until")).longValue() > System.currentTimeMillis());
        });
    }

    @Test
    void givenDetectedPack_thenPendingQuestionForConsoleAndAdmins_andNothingMerged() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            List<Component> chat = new ArrayList<>();
            doAnswer(i -> { chat.add(i.getArgument(0)); return null; }).when(admin).sendMessage(any(Component.class));
            assertEquals(PackQuestions.Decision.PENDING, ResourcePacks.decision(s));
            PackAsk.announce(s);
            String console1 = String.join("\n", log.stream().map(LogRecord::getMessage).toList());
            assertTrue(console1.contains("Another resource pack was found"), console1);
            assertTrue(console1.contains("/vadmin pack merge server.properties"), console1);
            assertTrue(console1.contains("Merge: players also get"), console1);
            String chatText = text(chat);
            assertTrue(chatText.contains("[Merge]") && chatText.contains("[Leave]") && chatText.contains("[Ask later]"), chatText);
            assertEquals(List.of(s), PackAsk.pending());
            assertNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()), "until the answer nothing is merged");
            assertEquals(PackSources.Status.READY, s.status);
        });
    }

    @Test
    void givenNotAdmin_thenNoChat() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            when(admin.isPermissionSet("vystorm_core.admin")).thenReturn(true);
            when(admin.hasPermission("vystorm_core.admin")).thenReturn(false);
            PackAsk.announce(readyServerPack("http://h/foreign.zip"));
            verify(admin, never()).sendMessage(any(Component.class));
            assertFalse(PackAsk.admin(admin), "a set node decides, also for operators");
        });
    }

    @Test
    void givenAnswerMerge_thenMerged_andRememberedAcrossRestart() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            assertTrue(PackAsk.answer(console, "server.properties", PackQuestions.Answer.MERGE));
            var merged = ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger());
            assertNotNull(merged);
            assertTrue(merged.files().containsKey("assets/f/textures/a.png"));
            assertTrue(merged.files().containsKey("assets/vystorm_screens/x.png"));
            assertEquals(PackSources.Status.MERGED, s.status);
            String file = Files.readString(dir.resolve("answers.yml"));
            assertTrue(file.contains("answer: merge") && file.contains("CONSOLE"), file);
            // restart: answers read back from the file
            ResourcePacks.QUESTIONS.clear();
            assertEquals(PackQuestions.Decision.PENDING, ResourcePacks.decision(s));
            PackAsk.load(Logger.getAnonymousLogger());
            assertEquals(PackQuestions.Decision.MERGE, ResourcePacks.decision(s));
        });
    }

    @Test
    void givenAnswerLeave_thenStaysSeparate_andAMergedPackLeavesCoresPack() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            PackAsk.answer(admin, "1", PackQuestions.Answer.MERGE);
            assertNotNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()));
            PackAsk.answer(admin, "server.properties", PackQuestions.Answer.LEAVE);
            assertNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()));
            assertEquals(PackSources.Status.READY, s.status, "no longer marked as merged");
            assertEquals("Alex", ResourcePacks.QUESTIONS.stored("server.properties").by());
        });
    }

    @Test
    void givenAnswer_whenPackMovesElsewhere_thenAskedAgain_andNotMerged() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            readyServerPack("http://h/foreign.zip");
            PackAsk.answer(console, "server.properties", PackQuestions.Answer.MERGE);
            var s = readyServerPack("http://h/foreign.zip?v=2");
            assertEquals(PackQuestions.Decision.MERGE, ResourcePacks.decision(s), "a new version keeps the answer");
            s = readyServerPack("http://other-host/foreign.zip");
            assertEquals(PackQuestions.Decision.PENDING, ResourcePacks.decision(s));
            assertNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()));
            PackAsk.announce(s);
            assertTrue(log.stream().anyMatch(r -> r.getMessage().contains("now comes from another place")));
        });
    }

    @Test
    void givenPolicyLeaveOrMerge_thenNoQuestion() throws Exception {
        withServer(PackQuestions.Policy.LEAVE, (admin, console, log) -> {
            UUID id = UUID.randomUUID();
            assertEquals("recorded", ResourcePacks.foreignPushed(admin, new PackWatch.Push(id, "http://h/a.zip", "", false)));
            assertTrue(log.isEmpty(), "no question with merge.policy leave");
            assertTrue(PackAsk.pending().isEmpty());
        });
        withServer(PackQuestions.Policy.MERGE, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            assertEquals(PackQuestions.Decision.MERGE, ResourcePacks.decision(s));
            assertNotNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()));
        });
    }

    @Test
    void givenBrokenOrUnreachablePack_whenAnsweredMerge_thenReported_andCoreSendsItsOwnPack() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            ResourcePacks.SOURCES.serverProperties("http://127.0.0.1/broken.zip", "", false);
            var s = ResourcePacks.SOURCES.get("server.properties");
            PackFetcher.Http http = (uri, timeout) -> new PackFetcher.Http.Response(200, null, 9, new ByteArrayInputStream("not a zip".getBytes(StandardCharsets.UTF_8)));
            var fetcher = new PackFetcher(dir.resolve("cache"), 1 << 20, Set.of(), host -> new InetAddress[] {InetAddress.getLoopbackAddress()}, http);
            // the answer itself (PackAsk.answer would also start a real download in the background)
            ResourcePacks.QUESTIONS.answer(s, PackQuestions.Answer.MERGE, "CONSOLE", "t");
            PackSources.fetch(s, fetcher, ResourcePacks.mergeSettings());
            assertEquals(PackSources.Status.NOT_MERGEABLE, s.status);
            assertNull(s.zip, "nothing of it is kept");
            assertNull(ResourcePacks.mergeInto(coreFiles(), Logger.getAnonymousLogger()), "Core's own pack");
            assertTrue(PackAsk.conflictLines("en", s).getFirst().startsWith("It cannot be merged"));
            PackFetcher.Http down = (uri, timeout) -> { throw new java.io.IOException("connection refused"); };
            var unreachable = new PackFetcher(dir.resolve("cache"), 1 << 20, Set.of(), host -> new InetAddress[] {InetAddress.getLoopbackAddress()}, down);
            PackSources.fetch(s, unreachable, ResourcePacks.mergeSettings());
            assertEquals(PackSources.Status.NOT_MERGEABLE, s.status);
            assertTrue(s.note.contains("connection refused"), s.note);
        });
    }

    @Test
    void givenMergeThatThrows_thenCoreSendsItsOwnPack() throws Exception {
        withServer(PackQuestions.Policy.MERGE, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            s.zip = zip(Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":34}}", "assets/f/textures/a.png", "a"));
            // a pack.mcmeta that is not an object makes the merge fail in mcmeta()
            Map<String, byte[]> brokenCore = new java.util.TreeMap<>(coreFiles());
            brokenCore.put("pack.mcmeta", "[1,2]".getBytes(StandardCharsets.UTF_8));
            assertNull(ResourcePacks.mergeInto(brokenCore, Logger.getAnonymousLogger()));
            assertNotEquals(PackSources.Status.MERGED, s.status);
        });
    }

    @Test
    void givenPendingPack_thenMenuShowsOriginSizeClashesAndTheChoices() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            var s = readyServerPack("http://h/foreign.zip");
            s.conflicts = new PackQuestions.Conflicts(1, 0, 0, 1, List.of("assets/f/textures/a.png -> vystorm-core", "assets/f/lang/en_us.json -> joined"), 2);
            ResourcePacks.SOURCES.pushed(UUID.randomUUID(), UUID.randomUUID(), "http://h/pushed.zip", "", false);
            var doc = Vystorm.vystorm_core.panel.PanelTesting.render("vystorm_core:packs", PackAskPanel.render(admin), admin);
            List<String> ids = Vystorm.vystorm_core.panel.PanelTesting.ids(doc);
            assertTrue(ids.containsAll(List.of("merge0", "leave0", "later0", "merge1", "leave1", "later1", "check1")), ids.toString());
            assertFalse(ids.contains("check0"), "a pack Core already read needs no check");
            String all = doc.toString();
            assertTrue(all.contains("server.properties (resource-pack=)"), all);
            assertTrue(all.contains("assets/f/textures/a.png -> Vystorm"), all);
            assertTrue(all.contains("waiting for your answer"), all);
            assertTrue(all.contains("Minecraft does not say which plugin"), all);
        });
    }

    @Test
    void givenIds_thenFoundByKeyNumberOrPrefix() throws Exception {
        withServer(PackQuestions.Policy.ASK, (admin, console, log) -> {
            readyServerPack("http://h/foreign.zip");
            UUID id = UUID.fromString("1a2b3c4d-0000-0000-0000-000000000000");
            ResourcePacks.SOURCES.pushed(UUID.randomUUID(), id, "http://h/p.zip", "", false);
            assertEquals("server.properties", PackAsk.find("SERVER.PROPERTIES").key);
            assertEquals("push:" + id, PackAsk.find("2").key);
            assertEquals("push:" + id, PackAsk.find("1a2b").key);
            assertNull(PackAsk.find("9"));
            assertFalse(PackAsk.answer(console, "nothing", PackQuestions.Answer.MERGE));
        });
    }
}
