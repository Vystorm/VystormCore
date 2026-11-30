package Vystorm.vystorm_core.pack.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 0.74.0: the admin's answers per foreign pack, the re-ask rule, the global policy and the conflict listing. */
class PackQuestionsTest {
    private static PackSources.MergeSettings policy(PackQuestions.Policy p) {
        return new PackSources.MergeSettings(p, true, true, true, List.of(), Set.of(), List.of(), 1 << 20, Set.of());
    }

    private static final PackSources.MergeSettings ASK = policy(PackQuestions.Policy.ASK);

    private static PackSources.Source serverPack(PackSources sources, String url, String sha1) {
        sources.serverProperties(url, sha1, false);
        return sources.get("server.properties");
    }

    @Test
    void givenUrl_whenOnlyVersionChanges_thenSameIdentity_andOtherHostOrFileIsNew() {
        String a = PackQuestions.urlIdentity("http://packs.example.net/pack.zip?v=3");
        assertEquals("http://packs.example.net:80/pack.zip", a);
        assertEquals(a, PackQuestions.urlIdentity("HTTP://Packs.Example.NET:80/pack.zip?v=4#x"));
        assertEquals(PackQuestions.urlIdentity("https://h/p/pack-0123456789abcdef0123.zip"), PackQuestions.urlIdentity("https://h/p/pack-fedcba98765432100000.zip"),
                "a hash in the file name is a version, not another pack");
        assertNotEquals(a, PackQuestions.urlIdentity("http://other.example.net/pack.zip"));
        assertNotEquals(a, PackQuestions.urlIdentity("http://packs.example.net/other.zip"));
        assertNotEquals(a, PackQuestions.urlIdentity("http://packs.example.net:8080/pack.zip"));
    }

    @Test
    void givenDetectedPack_whenNoAnswer_thenPending_andAnswerIsRemembered() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        var s = serverPack(sources, "http://h/pack.zip", "");
        assertEquals(PackQuestions.Decision.PENDING, q.decision(s, ASK));
        q.answer(s, PackQuestions.Answer.MERGE, "Alex", "2026-11-29T10:00");
        assertEquals(PackQuestions.Decision.MERGE, q.decision(s, ASK));
        q.answer(s, PackQuestions.Answer.LEAVE, "CONSOLE", "2026-11-29T10:01");
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(s, ASK));
        assertEquals("CONSOLE", q.stored("server.properties").by());
    }

    @Test
    void givenAnswer_whenHashChanges_thenKept_whenHostChanges_thenAskedAgain() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        var s = serverPack(sources, "http://h/pack.zip", "aa");
        q.answer(s, PackQuestions.Answer.MERGE, "Alex", "t");
        serverPack(sources, "http://h/pack.zip?t=2", "bb");
        assertEquals(PackQuestions.Decision.MERGE, q.decision(s, ASK), "an update keeps the answer");
        assertFalse(q.moved(s));
        serverPack(sources, "http://elsewhere/pack.zip", "bb");
        assertEquals(PackQuestions.Decision.PENDING, q.decision(s, ASK), "another place is another pack");
        assertTrue(q.moved(s));
        assertEquals(PackQuestions.Answer.MERGE, q.stored(s.key).answer(), "the old answer stays visible");
    }

    @Test
    void givenPushedPack_whenAnswered_thenPerPackId() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        UUID one = UUID.randomUUID(), two = UUID.randomUUID();
        sources.pushed(UUID.randomUUID(), one, "http://h/a.zip", "", false);
        sources.pushed(UUID.randomUUID(), two, "http://h/b.zip", "", false);
        q.answer(sources.get("push:" + one), PackQuestions.Answer.LEAVE, "Alex", "t");
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(sources.get("push:" + one), ASK));
        assertEquals(PackQuestions.Decision.PENDING, q.decision(sources.get("push:" + two), ASK));
    }

    @Test
    void givenGlobalPolicy_thenNoQuestions() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        var s = serverPack(sources, "http://h/pack.zip", "");
        assertEquals(PackQuestions.Decision.MERGE, q.decision(s, policy(PackQuestions.Policy.MERGE)));
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(s, policy(PackQuestions.Policy.LEAVE)));
        q.answer(s, PackQuestions.Answer.MERGE, "Alex", "t");
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(s, policy(PackQuestions.Policy.LEAVE)), "the policy wins over a stored answer");
        assertEquals(PackQuestions.Policy.ASK, PackQuestions.Policy.of("sometimes"));
        assertFalse(PackQuestions.Policy.known("sometimes"));
        assertEquals(PackQuestions.Policy.LEAVE, PackQuestions.Policy.of(" Leave "));
    }

    @Test
    void givenOwnerListExclusionsAndPerPlayer_thenNoQuestion() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        sources.owner("packs/extra.zip", Path.of("server"));
        assertEquals(PackQuestions.Decision.MERGE, q.decision(sources.get("owner:packs/extra.zip"), ASK), "the owner listed it himself");
        var s = serverPack(sources, "http://h/pack.zip", "");
        var excluded = new PackSources.MergeSettings(PackQuestions.Policy.ASK, true, true, true, List.of(), Set.of("server.properties"), List.of(), 1 << 20, Set.of());
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(s, excluded));
        UUID id = UUID.randomUUID();
        sources.pushed(UUID.randomUUID(), id, "http://h/one.zip", "", false);
        sources.pushed(UUID.randomUUID(), id, "http://h/two.zip", "", false);
        assertEquals(PackQuestions.Decision.LEAVE, q.decision(sources.get("push:" + id), ASK), "per-player packs are never merged");
    }

    @Test
    void givenAnswers_whenWrittenAndReadBack_thenSame_andBrokenEntriesSkipped() {
        PackSources sources = new PackSources();
        PackQuestions q = new PackQuestions();
        var s = serverPack(sources, "http://h/pack.zip", "");
        q.answer(s, PackQuestions.Answer.MERGE, "Alex", "2026-11-29T10:00");
        List<Map<String, Object>> file = q.toList();
        PackQuestions after = new PackQuestions();
        List<Map<String, Object>> withBroken = new java.util.ArrayList<>(file);
        withBroken.add(Map.of("key", "x", "answer", "maybe", "identity", "y"));
        withBroken.add(Map.of("answer", "merge"));
        assertEquals(2, after.load(withBroken).size());
        assertEquals(PackQuestions.Decision.MERGE, after.decision(s, ASK), "the answer survives a restart");
        assertEquals("Alex", after.stored("server.properties").by());
    }

    private static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test
    void givenTrialMerge_thenConflictsNameTheWinnerOfEveryClash() {
        Map<String, byte[]> core = new TreeMap<>();
        core.put("pack.mcmeta", b("{\"pack\":{\"pack_format\":88,\"description\":\"Vystorm\"}}"));
        core.put("assets/minecraft/shaders/core/text.vsh", b("core shader"));
        core.put("assets/vystorm/textures/a.png", b("core a"));
        core.put("assets/vystorm/lang/en_us.json", b("{\"a\":\"core\"}"));
        Map<String, byte[]> other = new TreeMap<>();
        other.put("pack.mcmeta", b("{\"pack\":{\"pack_format\":34,\"description\":\"x\"}}"));
        other.put("assets/minecraft/shaders/core/text.vsh", b("foreign shader"));
        other.put("assets/vystorm/textures/a.png", b("foreign a"));
        other.put("assets/vystorm/lang/en_us.json", b("{\"b\":\"other\"}"));
        other.put("assets/other/textures/own.png", b("own"));
        Map<String, byte[]> lower = new TreeMap<>();
        lower.put("assets/other/textures/own.png", b("lower own"));
        var trial = PackMerger.merge(List.of(new PackMerger.Layer("plugin:Low", "low", lower), new PackMerger.Layer("server.properties", "sp", other)),
                core, PackMerger.protectedPaths(core));
        var c = PackQuestions.conflicts("server.properties", trial, 3);
        assertEquals(4, c.total());
        assertEquals(2, c.vystormWins(), "Core's protected shader and its texture stay");
        assertEquals(1, c.joined(), "lang keys are joined");
        assertEquals(1, c.thisWins(), "it takes over the lower pack's file");
        assertEquals(0, c.otherWins());
        assertEquals(3, c.first().size());
        var all = PackQuestions.conflicts("server.properties", trial, 5).first();
        assertTrue(all.contains("assets/vystorm/textures/a.png -> vystorm-core"), all.toString());
        assertTrue(all.contains("assets/vystorm/lang/en_us.json -> joined"), all.toString());
        var low = PackQuestions.conflicts("plugin:Low", trial, 5);
        assertEquals(1, low.otherWins());
        assertEquals(List.of("assets/other/textures/own.png -> server.properties"), low.first());
        assertEquals(0, PackQuestions.conflicts("push:none", trial, 5).total());
    }
}
