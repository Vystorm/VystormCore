package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core.handoff.HandoffSection;
import Vystorm.vystorm_core.handoff.HandoffState;
import Vystorm.vystorm_core.handoff.LoadSource;
import Vystorm.vystorm_core.handoff.SectionCodec;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HandoffRuntimeTest {
    private final HandoffRuntime runtime = HandoffRuntime.get();
    private final Plugin plugin = mock(Plugin.class);
    private final Player player = mock(Player.class);
    private final UUID id = UUID.randomUUID();

    HandoffRuntimeTest() {
        when(plugin.getName()).thenReturn("HandoffTestPlugin");
        when(player.getName()).thenReturn("Steve");
        when(player.getUniqueId()).thenReturn(id);
    }

    @AfterEach void tearDown() { HandoffRuntime.release(plugin); }

    private static HandoffStore.StoredRow row(String section, int schema, String value) {
        return new HandoffStore.StoredRow("handofftestplugin", section, schema, 0, "w", 3, value.getBytes(StandardCharsets.UTF_8));
    }

    private static HandoffRuntime.Session loaded(Map<String, HandoffStore.StoredRow> rows, LoadSource source) {
        HandoffRuntime.Session s = new HandoffRuntime.Session(UUID.randomUUID(), HandoffState.LOADING);
        s.locked = true;
        s.epoch = 3;
        s.rows = rows;
        s.source = source;
        return s;
    }

    @Test void givenNotStarted_whenAsked_thenOffAndReadyAtOnce() throws Exception {
        assertFalse(runtime.active());
        assertEquals(HandoffState.OFF, runtime.state(id));
        assertEquals(HandoffState.OFF, runtime.whenReady(id).get());
    }

    @Test void givenBadRegistrations_whenRegistering_thenRejected() {
        assertThrows(IllegalArgumentException.class, () -> runtime.register(plugin, "Bad Key", 1, SectionCodec.text()));
        assertThrows(IllegalArgumentException.class, () -> runtime.register(plugin, "levels", 0, SectionCodec.text()));
        HandoffSection<String> section = runtime.register(plugin, "levels", 1, SectionCodec.text());
        assertEquals("handofftestplugin", section.owner());
        assertThrows(IllegalArgumentException.class, () -> runtime.register(plugin, "levels", 2, SectionCodec.text()));
    }

    @Test void givenStoredAndMissingRows_whenApplied_thenLoadedWithSourceAndReady() throws Exception {
        List<String> calls = new ArrayList<>();
        runtime.register(plugin, "levels", 2, SectionCodec.text()).onLoad((p, data, source) -> calls.add("levels=" + data + "/" + source));
        runtime.register(plugin, "pets", 1, SectionCodec.text()).onLoad((p, data, source) -> calls.add("pets=" + data + "/" + source));
        HandoffRuntime.Session s = loaded(Map.of("handofftestplugin:levels", row("levels", 1, "12")), LoadSource.TAKEN_OVER);
        runtime.apply(player, s);
        assertEquals(List.of("levels=12/TAKEN_OVER", "pets=null/FIRST_JOIN"), calls);
        assertEquals(HandoffState.READY, s.state);
        assertEquals(HandoffState.READY, s.ready.get());
    }

    @Test void givenOneRowFromANewerSchema_whenApplied_thenNothingLoadsAndThePlayerIsHeld() throws Exception {
        List<String> calls = new ArrayList<>();
        runtime.register(plugin, "levels", 2, SectionCodec.text()).onLoad((p, data, source) -> calls.add("levels"));
        runtime.register(plugin, "pets", 1, SectionCodec.text()).onLoad((p, data, source) -> calls.add("pets"));
        HandoffRuntime.Session s = loaded(Map.of(
                "handofftestplugin:levels", row("levels", 2, "12"),
                "handofftestplugin:pets", row("pets", 5, "dog")), LoadSource.STORED);
        runtime.apply(player, s);
        assertEquals(List.of(), calls, "all or nothing: no section loads when one cannot");
        assertEquals(HandoffState.RECOVERY, s.ready.get());
        assertFalse(HandoffState.RECOVERY.writable());
    }

    @Test void givenUnreadableRow_whenApplied_thenHeldInRecovery() throws Exception {
        runtime.register(plugin, "levels", 1, SectionCodec.of(v -> new byte[0], (data, schema) -> { throw new IllegalStateException("broken"); }));
        HandoffRuntime.Session s = loaded(Map.of("handofftestplugin:levels", row("levels", 1, "x")), LoadSource.STORED);
        runtime.apply(player, s);
        assertEquals(HandoffState.RECOVERY, s.ready.get());
    }

    @Test void givenFailingLoadHandler_whenApplied_thenThatSectionIsNeverSavedButOthersAre() throws Exception {
        runtime.register(plugin, "levels", 1, SectionCodec.text()).onLoad((p, data, source) -> { throw new IllegalStateException("plugin bug"); });
        runtime.register(plugin, "pets", 1, SectionCodec.text());
        HandoffRuntime.Session s = loaded(Map.of(), LoadSource.STORED);
        runtime.apply(player, s);
        assertEquals(HandoffState.READY, s.ready.get());
        assertEquals(java.util.Set.of("handofftestplugin:levels"), s.skip);
    }

    @Test void givenUnavailableDatabase_whenApplied_thenSettledUnavailableWithoutLoads() throws Exception {
        List<String> calls = new ArrayList<>();
        runtime.register(plugin, "levels", 1, SectionCodec.text()).onLoad((p, data, source) -> calls.add("x"));
        HandoffRuntime.Session s = new HandoffRuntime.Session(UUID.randomUUID(), HandoffState.UNAVAILABLE);
        runtime.apply(player, s);
        assertEquals(HandoffState.UNAVAILABLE, s.ready.get());
        assertTrue(calls.isEmpty(), "fail closed: never load local data instead");
    }

    // Live network test 2026-12-14: the proxy's switch signal reached the target after the login had started; the
    // preload then took the lock a second time under the same server id (TAKE_OWN, epoch +1), the login's session kept
    // the older epoch and the player was kicked at the next lease renewal ("Another server took over your data").
    @Test void givenLoginStarted_whenSwitchSignalArrives_thenThePreloadDoesNotTakeTheLockAgain() throws Exception {
        UUID player = UUID.randomUUID();
        java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger opens = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Function<UUID, HandoffRuntime.Session> slowOpen = p -> {
            opens.incrementAndGet();
            inside.countDown();
            try { go.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            return new HandoffRuntime.Session(p, HandoffState.LOADING);
        };
        java.util.concurrent.CompletableFuture<HandoffRuntime.Session> login =
                java.util.concurrent.CompletableFuture.supplyAsync(() -> runtime.loginSession(player, 5_000, slowOpen));
        assertTrue(inside.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertNull(runtime.startPreload(player, Runnable::run, p -> { opens.incrementAndGet(); return new HandoffRuntime.Session(p, HandoffState.LOADING); }),
                "a login is already taking the lock");
        go.countDown();
        HandoffRuntime.Session s = login.get(5, java.util.concurrent.TimeUnit.SECONDS);
        runtime.finishLogin(player, s);
        assertEquals(1, opens.get(), "one acquisition per player");
    }

    @Test void givenPreloadRunning_whenTheLoginArrives_thenItUsesThePreloadedSession() throws Exception {
        UUID player = UUID.randomUUID();
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger opens = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var preload = runtime.startPreload(player, pool, p -> {
                opens.incrementAndGet();
                try { go.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                return new HandoffRuntime.Session(p, HandoffState.LOADING);
            });
            assertNotNull(preload);
            java.util.concurrent.CompletableFuture<HandoffRuntime.Session> login = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> runtime.loginSession(player, 5_000, p -> { opens.incrementAndGet(); return new HandoffRuntime.Session(p, HandoffState.LOADING); }));
            go.countDown();
            HandoffRuntime.Session s = login.get(5, java.util.concurrent.TimeUnit.SECONDS);
            runtime.finishLogin(player, s);
            assertSame(preload.get(), s);
            assertEquals(1, opens.get());
            assertFalse(s.claim(), "the login claimed it, so the preload timer must not release it");
        } finally {
            pool.shutdownNow();
        }
    }

    // Live network test 2026-12-14 (database stopped for 30 s right before a switch): the old server's final save failed
    // once and went to a recovery file at once; the new server then continued from the last autosave (114 changes only
    // in the file). A failed final save is now retried until the database answers (the file stays as a safety copy).
    @Test void givenDatabaseDownForAWhile_whenTheFinalSaveIsRetried_thenItIsSavedAndTheFirstFailureReportedOnce() throws Exception {
        java.util.concurrent.atomic.AtomicInteger tries = new java.util.concurrent.atomic.AtomicInteger();
        List<String> failures = new ArrayList<>();
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        HandoffRuntime.FinalOutcome outcome = HandoffRuntime.saveUntilDone(() -> {
            if (tries.incrementAndGet() < 4) throw new java.sql.SQLException("Communications link failure");
            return HandoffStore.SaveOutcome.SAVED;
        }, failure -> failures.add(failure.getMessage()), clock::addAndGet, clock::get, 60_000, () -> true);
        assertEquals(HandoffRuntime.FinalOutcome.SAVED, outcome);
        assertEquals(4, tries.get());
        assertEquals(List.of("Communications link failure"), failures);
    }

    @Test void givenDatabaseNeverBack_whenRetrying_thenGivesUpAfterTheLimitOrWhenStopped() throws Exception {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        HandoffRuntime.Attempt down = () -> { throw new java.sql.SQLException("down"); };
        assertEquals(HandoffRuntime.FinalOutcome.GAVE_UP,
                HandoffRuntime.saveUntilDone(down, f -> { }, clock::addAndGet, clock::get, 5_000, () -> true));
        java.util.concurrent.atomic.AtomicInteger tries = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(HandoffRuntime.FinalOutcome.GAVE_UP, HandoffRuntime.saveUntilDone(() -> { tries.incrementAndGet(); throw new java.sql.SQLException("down"); },
                f -> { }, clock::addAndGet, clock::get, 600_000, () -> false));
        assertEquals(1, tries.get(), "a stopping server does not keep retrying");
        assertEquals(HandoffRuntime.FinalOutcome.FENCED, HandoffRuntime.saveUntilDone(() -> HandoffStore.SaveOutcome.FENCED,
                f -> { }, clock::addAndGet, clock::get, 600_000, () -> true));
    }

    @Test void givenHandoffOff_whenApplied_thenLocalLoadAndOff() throws Exception {
        List<LoadSource> calls = new ArrayList<>();
        runtime.register(plugin, "levels", 1, SectionCodec.text()).onLoad((p, data, source) -> calls.add(source));
        HandoffRuntime.Session s = new HandoffRuntime.Session(UUID.randomUUID(), HandoffState.OFF);
        runtime.apply(player, s);
        assertEquals(List.of(LoadSource.LOCAL), calls);
        assertEquals(HandoffState.OFF, s.ready.get());
    }
}
