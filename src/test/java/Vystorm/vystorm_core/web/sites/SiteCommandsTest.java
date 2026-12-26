package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.internal.sites.SiteCommandRoutes;
import Vystorm.vystorm_core.web.internal.sites.SiteCommandStore;
import Vystorm.vystorm_core.web.internal.sites.SiteCommandTemplate;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Website commands (0.90.0): only released templates run, values cannot add arguments, every request runs once. */
class SiteCommandsTest {
    static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");
    static final UUID STEVE = UUID.fromString("11111111-2222-3333-4444-555555555555");
    @TempDir Path dir;
    final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    SiteStore sites;
    SiteCommandStore commands;
    String secret;
    final List<String> ran = new ArrayList<>();
    final List<String> log = new ArrayList<>();
    boolean online = true;
    java.util.function.Consumer<String> runHook;

    @BeforeEach
    void setUp() {
        sites = new SiteStore(dir.resolve("web/sites.yml"), clock);
        secret = sites.create("shop", "Shop", URI.create("https://e.net/")).secretBase64url();
        commands = new SiteCommandStore(dir.resolve("web/site-commands.yml"));
    }

    SiteCommandRoutes routes(int perMinute) {
        return new SiteCommandRoutes(sites, commands, clock, () -> perMinute, new SiteCommandRoutes.Hooks() {
            @Override public Optional<SiteCommandRoutes.Target> player(String player) {
                return player.equals("Steve") || player.equals(STEVE.toString()) ? Optional.of(new SiteCommandRoutes.Target(STEVE, "Steve")) : Optional.empty();
            }
            @Override public boolean online(UUID player) { return online; }
            @Override public void run(String line) { ran.add(line); if (runHook != null) runHook.accept(line); }
            @Override public void log(String line) { log.add(line); }
        });
    }

    byte[] body(String site, long time, String id, String command, String player, Map<String, String> values, String useSecret) {
        JsonObject o = new JsonObject();
        o.addProperty("site", site);
        o.addProperty("time", time);
        o.addProperty("id", id);
        o.addProperty("command", command);
        o.addProperty("player", player);
        JsonObject v = new JsonObject();
        values.forEach(v::addProperty);
        o.add("values", v);
        o.addProperty("auth", SiteCommandRoutes.auth(Base64.getUrlDecoder().decode(useSecret), site, time, id, command, player, values));
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    byte[] body(String id, String command, Map<String, String> values) {
        return body("shop", NOW.getEpochSecond(), id, command, "Steve", values, secret);
    }

    // ---- templates ---------------------------------------------------------------------------------------------

    @Test void givenTemplate_whenRendered_thenPlayerUuidAndValuesFilledIn() {
        assertEquals("give Steve diamond 5 11111111-2222-3333-4444-555555555555",
                SiteCommandTemplate.render("give {player} diamond {amount} {uuid}", "Steve", STEVE, Map.of("amount", "5")));
    }

    @Test void givenValueThatWouldAddArguments_whenRendered_thenRefused() {
        for (String bad : List.of("5 @a", "5;op Steve", "5\nstop", "../x", "\"5\"", "", "a".repeat(65), "5/op"))
            assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.render("give {player} diamond {amount}", "Steve", STEVE, Map.of("amount", bad)), bad);
    }

    @Test void givenMissingOrExtraValue_whenRendered_thenRefused() {
        assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.render("give {player} diamond {amount}", "Steve", STEVE, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.render("say hi {player}", "Steve", STEVE, Map.of("amount", "5")));
    }

    @Test void givenTemplates_whenValidated_thenSlashDroppedAndBrokenOnesRefused() {
        assertEquals("give {player} diamond {amount}", SiteCommandTemplate.validate("/give {player} diamond {amount}"));
        for (String bad : List.of("", "  ", "give {player", "say {Bad Name}", "say a\nstop", "say §c", "x".repeat(300)))
            assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.validate(bad), bad);
        assertEquals(Set.of("amount"), SiteCommandTemplate.values("give {player} diamond {amount} {uuid}"));
    }

    @Test void givenValues_whenCanonical_thenSortedPairs() {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("b", "2"); v.put("a", "1");
        assertEquals("a=1&b=2", SiteCommandTemplate.canonical(v));
        assertEquals("", SiteCommandTemplate.canonical(Map.of()));
    }

    // ---- store ---------------------------------------------------------------------------------------------------

    @Test void givenStore_whenTemplatesAddedAndReloaded_thenKeptAndFileOwnerOnly() throws Exception {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.queue("shop", "reward", true);
        var again = new SiteCommandStore(dir.resolve("web/site-commands.yml"));
        var t = again.get("shop", "reward").orElseThrow();
        assertEquals("give {player} diamond {amount}", t.template());
        assertTrue(t.queue());
        assertTrue(again.enabled("shop"));
        if (Files.getFileStore(dir).supportsFileAttributeView("posix"))
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("web/site-commands.yml"))));
    }

    // ---- endpoint ------------------------------------------------------------------------------------------------

    @Test void givenReleasedCommandAndOnlinePlayer_whenWebsitePosts_thenRunsOnceAndAnswersDoneWithMac() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        var r = routes(30).command(body("order-1", "reward", Map.of("amount", "5")));
        assertEquals(200, r.status(), r.json());
        JsonObject o = JsonParser.parseString(r.json()).getAsJsonObject();
        assertEquals("done", o.get("status").getAsString());
        assertEquals(SiteCommandRoutes.responseMac(Base64.getUrlDecoder().decode(secret), "shop", "order-1", "done"), o.get("mac").getAsString());
        assertEquals(List.of("give Steve diamond 5"), ran);
        assertTrue(log.getFirst().contains("shop") && log.getFirst().contains("reward") && log.getFirst().contains("give Steve diamond 5"), log.toString());
    }

    @Test void givenSameRequestIdAgainLaterOrAfterRestart_whenPosted_thenSameAnswerAndRunsOnlyOnce() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        var routes = routes(30);
        assertEquals(200, routes.command(body("order-1", "reward", Map.of("amount", "5"))).status());
        now.set(NOW.plusSeconds(600));
        var again = routes.command(body("shop", now.get().getEpochSecond(), "order-1", "reward", "Steve", Map.of("amount", "5"), secret));
        assertEquals(200, again.status(), again.json());
        assertEquals("done", JsonParser.parseString(again.json()).getAsJsonObject().get("status").getAsString());
        var restarted = routes(30).command(body("shop", now.get().getEpochSecond(), "order-1", "reward", "Steve", Map.of("amount", "5"), secret));
        assertEquals(200, restarted.status(), "a server restart does not forget the id");
        assertEquals(1, ran.size());
    }

    @Test void givenRefusedRequest_whenRetriedWithTheSameId_thenItCanStillRun() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        var routes = routes(30);
        assertEquals(422, routes.command(body("order-7", "reward", Map.of("amount", "5 @a"))).status());
        online = false;
        assertEquals(409, routes.command(body("order-8", "reward", Map.of("amount", "5"))).status(), "offline without queue");
        online = true;
        assertEquals(200, routes.command(body("order-7", "reward", Map.of("amount", "5"))).status());
        assertEquals(200, routes.command(body("order-8", "reward", Map.of("amount", "5"))).status());
        assertEquals(2, ran.size());
    }

    @Test void givenWrongSecretOldTimeOrUnknownSite_whenPosted_thenUnauthorized() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        String other = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        var routes = routes(30);
        assertEquals(401, routes.command(body("shop", NOW.getEpochSecond(), "a", "reward", "Steve", Map.of("amount", "5"), other)).status());
        assertEquals(401, routes.command(body("shop", NOW.getEpochSecond() - 120, "b", "reward", "Steve", Map.of("amount", "5"), secret)).status());
        assertEquals(401, routes.command(body("nope", NOW.getEpochSecond(), "c", "reward", "Steve", Map.of("amount", "5"), secret)).status());
        assertTrue(ran.isEmpty());
    }

    @Test void givenTamperedValue_whenPosted_thenUnauthorized() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        String json = new String(body("t", "reward", Map.of("amount", "5")), StandardCharsets.UTF_8).replace("\"5\"", "\"64\"");
        assertEquals(401, routes(30).command(json.getBytes(StandardCharsets.UTF_8)).status());
        assertTrue(ran.isEmpty());
    }

    @Test void givenCommandsOffUnknownOrBadValue_whenPosted_thenRefusedWithItsCode() {
        var routes = routes(30);
        assertEquals(403, routes.command(body("x1", "reward", Map.of("amount", "5"))).status(), "nothing released yet");
        commands.add("shop", "reward", "give {player} diamond {amount}");
        assertEquals(404, routes.command(body("x2", "other", Map.of())).status());
        assertEquals(422, routes.command(body("x3", "reward", Map.of("amount", "5 @a"))).status());
        assertEquals(422, routes.command(body("shop", NOW.getEpochSecond(), "x4", "reward", "Nobody", Map.of("amount", "5"), secret)).status());
        commands.setEnabled("shop", false);
        assertEquals(403, routes.command(body("x5", "reward", Map.of("amount", "5"))).status());
        assertTrue(ran.isEmpty());
    }

    @Test void givenOfflinePlayer_whenQueuedTemplate_thenQueuedAndRunAtJoin() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.queue("shop", "reward", true);
        online = false;
        var routes = routes(30);
        var r = routes.command(body("q1", "reward", Map.of("amount", "5")));
        assertEquals("queued", JsonParser.parseString(r.json()).getAsJsonObject().get("status").getAsString());
        assertTrue(ran.isEmpty());
        routes.joined(STEVE, "Steve");
        assertEquals(List.of("give Steve diamond 5"), ran);
        assertTrue(log.getLast().startsWith(NOW.toString()) && log.getLast().contains("give Steve diamond 5"), "every log line has its time: " + log.getLast());
        routes.joined(STEVE, "Steve");
        assertEquals(1, ran.size(), "a queued command runs once");
    }

    @Test void givenOfflinePlayerAndNoQueue_whenPosted_thenOfflineAnswerAndNothingRuns() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        online = false;
        assertEquals(409, routes(30).command(body("o1", "reward", Map.of("amount", "5"))).status());
        assertTrue(ran.isEmpty());
    }

    @Test void givenMoreRequestsThanTheLimit_whenPosted_thenTooManyUntilTheMinuteIsOver() {
        commands.add("shop", "hello", "say hi {player}");
        var routes = routes(2);
        assertEquals(200, routes.command(body("r1", "hello", Map.of())).status());
        assertEquals(200, routes.command(body("r2", "hello", Map.of())).status());
        assertEquals(429, routes.command(body("r3", "hello", Map.of())).status());
        now.set(NOW.plusSeconds(61));
        assertEquals(200, routes.command(body("shop", now.get().getEpochSecond(), "r4", "hello", "Steve", Map.of(), secret)).status());
    }

    @Test void givenQueuedCommand_whenThePlayerRenamedBeforeJoining_thenItUsesTheNewName() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.queue("shop", "reward", true);
        online = false;
        routes(30).command(body("n1", "reward", Map.of("amount", "5")));
        routes(30).joined(STEVE, "Steve_New");
        assertEquals(List.of("give Steve_New diamond 5"), ran);
    }

    @Test void givenQueuedCommands_whenSiteOffTemplateRemovedOrSiteForgotten_thenKeptDroppedOrPurged() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.add("shop", "hello", "say hi {player}");
        commands.queue("shop", "reward", true);
        commands.queue("shop", "hello", true);
        online = false;
        var routes = routes(30);
        routes.command(body("k1", "reward", Map.of("amount", "5")));
        routes.command(body("k2", "hello", Map.of()));
        commands.setEnabled("shop", false);
        routes.joined(STEVE, "Steve");
        assertTrue(ran.isEmpty(), "nothing runs while the site is off");
        commands.setEnabled("shop", true);
        commands.remove("shop", "hello");
        routes.joined(STEVE, "Steve");
        assertEquals(List.of("give Steve diamond 5"), ran, "kept while off, the removed template is dropped");
        routes.command(body("k3", "reward", Map.of("amount", "1")));
        commands.forget("shop");
        commands.add("shop", "reward", "give {player} diamond {amount}");
        routes.joined(STEVE, "Steve");
        assertEquals(1, ran.size(), "a removed site leaves nothing waiting");
    }

    @Test void givenTemplatesAnAdminCouldGetWrong_whenValidated_thenPlaceholderFirstWordRefusedAndRangesEnforced() {
        assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.validate("{action} {player}"));
        assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.validate("/{cmd}"));
        assertEquals("give {player} diamond {amount:1-64}", SiteCommandTemplate.validate("give {player} diamond {amount:1-64}"));
        assertEquals(Set.of("amount"), SiteCommandTemplate.values("give {player} diamond {amount:1-64}"));
        assertEquals("give Steve diamond 64", SiteCommandTemplate.render("give {player} diamond {amount:1-64}", "Steve", STEVE, Map.of("amount", "64")));
        for (String bad : List.of("0", "65", "-1", "1e3", "NaN", "5.5"))
            assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.render("give {player} diamond {amount:1-64}", "Steve", STEVE, Map.of("amount", bad)), bad);
        for (String bad : List.of("-5", "+5", "-s"))
            assertThrows(IllegalArgumentException.class, () -> SiteCommandTemplate.render("eco give {player} {amount}", "Steve", STEVE, Map.of("amount", bad)), "no leading sign: " + bad);
    }

    // ---- join drain (0.91.0 review fix) ----------------------------------------------------------------------------

    @Test void givenCommandQueuedWhileJoinRuns_whenJoinFinishes_thenTheNewCommandStillWaits() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.queue("shop", "reward", true);
        online = false;
        var routes = routes(30);
        routes.command(body("g1", "reward", Map.of("amount", "5")));
        runHook = line -> { runHook = null; routes.command(body("g2", "reward", Map.of("amount", "7"))); };
        routes.joined(STEVE, "Steve");
        assertEquals(List.of("give Steve diamond 5"), ran);
        assertEquals(1, new SiteCommandStore(dir.resolve("web/site-commands.yml")).queued(STEVE).size(), "the command that came in meanwhile is on disk");
        routes.joined(STEVE, "Steve");
        assertEquals(List.of("give Steve diamond 5", "give Steve diamond 7"), ran);
    }

    @Test void givenFailingQueuedCommand_whenJoined_thenOthersRunAndNothingRunsAgain() {
        commands.add("shop", "reward", "give {player} diamond {amount}");
        commands.queue("shop", "reward", true);
        online = false;
        var routes = routes(30);
        routes.command(body("f1", "reward", Map.of("amount", "5")));
        routes.command(body("f2", "reward", Map.of("amount", "6")));
        runHook = line -> { if (line.endsWith(" 5")) throw new IllegalStateException("boom"); };
        assertDoesNotThrow(() -> routes.joined(STEVE, "Steve"));
        assertEquals(List.of("give Steve diamond 5", "give Steve diamond 6"), ran);
        assertTrue(log.stream().anyMatch(l -> l.contains("failed at join") && l.contains("boom")), log.toString());
        routes.joined(STEVE, "Steve");
        assertEquals(2, ran.size(), "a failed command does not bring the others back");
    }

    @Test void givenDeferredWriter_whenDrained_thenTheFileIsWrittenByTheWriterOnly() {
        List<Runnable> writes = new ArrayList<>();
        var store = new SiteCommandStore(dir.resolve("web/q.yml"), writes::add);
        store.add("shop", "reward", "give {player} diamond {amount}");
        store.enqueue(STEVE, "shop", "reward", Map.of("amount", "5"));
        assertEquals(1, store.drain(STEVE, q -> true).size());
        assertTrue(store.queued(STEVE).isEmpty());
        assertEquals(1, new SiteCommandStore(dir.resolve("web/q.yml")).queued(STEVE).size(), "nothing written on the calling thread");
        assertEquals(1, writes.size());
        writes.getFirst().run();
        assertTrue(new SiteCommandStore(dir.resolve("web/q.yml")).queued(STEVE).isEmpty());
        store.enqueue(STEVE, "shop", "reward", Map.of("amount", "6"));
        store.drain(STEVE, q -> true);
        store.flush();
        assertTrue(new SiteCommandStore(dir.resolve("web/q.yml")).queued(STEVE).isEmpty(), "flush writes what still waits");
        writes.getLast().run();
        assertTrue(new SiteCommandStore(dir.resolve("web/q.yml")).queued(STEVE).isEmpty(), "the late writer task changes nothing after flush");
    }
}
