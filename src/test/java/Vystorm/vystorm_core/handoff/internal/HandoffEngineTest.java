package Vystorm.vystorm_core.handoff.internal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class HandoffEngineTest {
    @TempDir Path dir;
    private JdbcHandoffStore store;
    private final UUID player = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    @BeforeEach void setUp() throws Exception { store = SqliteStores.store(dir.resolve("db.sqlite")); }

    private HandoffEngine real(String server) { return new HandoffEngine(store, server, System::currentTimeMillis, Thread::sleep); }

    // ---- pure decision table ----

    @Test void givenRows_whenDeciding_thenRulesApplyInOrder() {
        long now = 1_000_000;
        var free = Optional.of(new HandoffStore.LockRow("b", 3, 9, now + 10_000, HandoffStore.FREE));
        var mine = Optional.of(new HandoffStore.LockRow("a", 3, 9, now + 10_000, HandoffStore.ONLINE));
        var expired = Optional.of(new HandoffStore.LockRow("b", 3, 9, now, HandoffStore.ONLINE));
        var held = Optional.of(new HandoffStore.LockRow("b", 3, 9, now + 1, HandoffStore.ONLINE));
        assertEquals(HandoffEngine.Decision.INSERT, HandoffEngine.decide(Optional.empty(), "a", now, false));
        assertEquals(HandoffEngine.Decision.TAKE_FREE, HandoffEngine.decide(free, "a", now, false));
        assertEquals(HandoffEngine.Decision.TAKE_OWN, HandoffEngine.decide(mine, "a", now, false));
        assertEquals(HandoffEngine.Decision.TAKE_EXPIRED, HandoffEngine.decide(expired, "a", now, false), "until is database time; equal means expired");
        assertEquals(HandoffEngine.Decision.WAIT, HandoffEngine.decide(held, "a", now, false));
        assertEquals(HandoffEngine.Decision.TAKE_FORCED, HandoffEngine.decide(held, "a", now, true));
    }

    // ---- acquire against the embedded database ----

    @Test void givenNoRow_whenAcquired_thenEpochOneAndFirstRow() throws Exception {
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) real("a").acquire(player, 45_000, 0, false);
        assertEquals(1, got.epoch());
        assertTrue(got.previous().isEmpty());
        assertFalse(got.tookOver());
    }

    @Test void givenHeldElsewhere_whenWaitRunsOut_thenHeldWithBackoffAndNoWrite() throws Exception {
        real("a").acquire(player, 45_000, 0, false);
        AtomicLong clock = new AtomicLong(0);
        List<Long> sleeps = new ArrayList<>();
        HandoffEngine b = new HandoffEngine(store, "b", clock::get, millis -> { sleeps.add(millis); clock.addAndGet(millis); });
        HandoffEngine.Acquire got = b.acquire(player, 45_000, 1_000, false);
        assertEquals(new HandoffEngine.Held("a", HandoffStore.ONLINE), got);
        assertEquals(List.of(50L, 100L, 200L, 400L, 250L), sleeps, "50 ms doubling to 500 ms, cut at the deadline");
        assertEquals(1, store.lock(player).orElseThrow().epoch());
    }

    @Test void givenHeldElsewhere_whenWaitRunsOutAndPolicyTakesOver_thenForcedWithNewEpoch() throws Exception {
        real("a").acquire(player, 45_000, 0, false);
        AtomicLong clock = new AtomicLong(0);
        HandoffEngine b = new HandoffEngine(store, "b", clock::get, millis -> clock.addAndGet(millis));
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) b.acquire(player, 45_000, 300, true);
        assertEquals(HandoffEngine.Decision.TAKE_FORCED, got.how());
        assertEquals(2, got.epoch());
        assertTrue(got.tookOver());
        assertEquals(Optional.of("a"), got.previous());
        // the old owner can no longer write
        assertEquals(HandoffStore.SaveOutcome.FENCED, store.save(player, "a", 1, List.of(), true, 45_000));
    }

    @Test void givenCrashedOwner_whenLeaseExpired_thenTakenOverAfterAShortConfirmation() throws Exception {
        real("a").acquire(player, 1, 0, false); // lease of 1 ms: a "crashed" right after
        Thread.sleep(20);
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) new HandoffEngine(store, "b", System::currentTimeMillis, Thread::sleep, 50).acquire(player, 45_000, 0, false);
        assertEquals(HandoffEngine.Decision.TAKE_EXPIRED, got.how());
        assertEquals(2, got.epoch());
        assertEquals(Set.of(player), store.renew("a", java.util.Map.of(player, 1L), 45_000), "the crashed server's renewal fails");
    }

    // Live network test 2026-12-14 (database down 30 s during a switch): when the database came back, the old server's
    // retried final save and the new server's take-over of the (now expired) lease ran at the same moment; the take-over
    // won and the player continued from his last autosave. An expired lease is now only taken after it stayed
    // unchanged for a short confirmation time, so an owner that is still alive saves and releases first.
    @Test void givenExpiredLeaseWhoseOwnerStillSaves_whenConfirming_thenTheOwnerSavesFirstAndNothingIsTakenOver() throws Exception {
        HandoffEngine.Acquired a = (HandoffEngine.Acquired) real("a").acquire(player, 1, 0, false); // lease runs out at once
        Thread.sleep(20);
        HandoffEngine b = new HandoffEngine(store, "b", System::currentTimeMillis, Thread::sleep, 400);
        java.util.concurrent.CompletableFuture<HandoffEngine.Acquire> taking = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return b.acquire(player, 45_000, 0, false); } catch (Exception e) { throw new IllegalStateException(e); }
        });
        Thread.sleep(150);
        assertEquals(HandoffStore.SaveOutcome.SAVED, store.save(player, "a", a.epoch(),
                List.of(new HandoffStore.SectionWrite("p", "s", 1, 0, "w", new byte[] {7})), true, 45_000), "the owner's late save still counts");
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) taking.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(HandoffEngine.Decision.TAKE_FREE, got.how());
        assertFalse(got.tookOver());
    }

    @Test void givenExpiredLeaseThatStaysUnchanged_whenConfirmed_thenTakenOverAfterTheConfirmationTime() throws Exception {
        real("a").acquire(player, 1, 0, false);
        Thread.sleep(20);
        AtomicLong clock = new AtomicLong(0);
        List<Long> sleeps = new ArrayList<>();
        HandoffEngine b = new HandoffEngine(store, "b", clock::get, millis -> { sleeps.add(millis); clock.addAndGet(millis); }, 2_000);
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) b.acquire(player, 45_000, 0, false);
        assertEquals(HandoffEngine.Decision.TAKE_EXPIRED, got.how());
        assertEquals(2_000L, sleeps.stream().mapToLong(Long::longValue).sum(), "waited exactly the confirmation time, also with no login wait");
    }

    @Test void givenOwnerThatHandsOverWhenAsked_whenAnotherServerWaitsAndAsks_thenFreedLongBeforeTheWaitEnds() throws Exception {
        HandoffEngine.Acquired a = (HandoffEngine.Acquired) real("a").acquire(player, 45_000, 0, false);
        java.util.concurrent.CompletableFuture<Void> owner = java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {   // server a's poll: hands the player over once he is wanted elsewhere
                while (!store.wanted("a").contains(player)) Thread.sleep(20);
                store.save(player, "a", a.epoch(), List.of(), true, 45_000);
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
        long start = System.currentTimeMillis();
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) real("b").acquire(player, 45_000, 10_000, false, true);
        owner.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(HandoffEngine.Decision.TAKE_FREE, got.how());
        assertTrue(System.currentTimeMillis() - start < 3_000, "no full wait");
    }

    @Test void givenWaitWithoutAsking_whenHeld_thenTheOwnerIsNotDisturbed() throws Exception {
        real("a").acquire(player, 45_000, 0, false);
        assertInstanceOf(HandoffEngine.Held.class, real("b").acquire(player, 45_000, 100, false));
        assertEquals(Set.of(), store.wanted("a"), "reclaims, offline edits and retries never ask");
    }

    @Test void givenOwnLeftoverLock_whenAcquiredAgain_thenTakenWithNewEpoch() throws Exception {
        real("a").acquire(player, 45_000, 0, false);
        HandoffEngine.Acquired got = (HandoffEngine.Acquired) real("a").acquire(player, 45_000, 0, false);
        assertEquals(HandoffEngine.Decision.TAKE_OWN, got.how());
        assertEquals(2, got.epoch());
    }

    @Test void givenOwnerSavingWhileOtherWaits_whenReleased_thenOtherGetsItAndSeesTheData() throws Exception {
        HandoffEngine.Acquired a = (HandoffEngine.Acquired) real("a").acquire(player, 45_000, 0, false);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> saver = pool.submit(() -> {
                Thread.sleep(300);
                return store.save(player, "a", a.epoch(), List.of(new HandoffStore.SectionWrite("skills", "levels", 1, 0, "a",
                        "level 12".getBytes(StandardCharsets.UTF_8))), true, 45_000);
            });
            long start = System.currentTimeMillis();
            HandoffEngine.Acquired b = (HandoffEngine.Acquired) real("b").acquire(player, 45_000, 5_000, false);
            long waited = System.currentTimeMillis() - start;
            saver.get(5, TimeUnit.SECONDS);
            assertEquals(HandoffEngine.Decision.TAKE_FREE, b.how());
            assertFalse(b.tookOver());
            assertEquals(2, b.epoch());
            assertTrue(waited >= 250 && waited < 3_000, "waited " + waited + " ms");
            assertEquals("level 12", new String(store.row(player, "skills", "levels").orElseThrow().payload(), StandardCharsets.UTF_8));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void givenManyServersRacingForOnePlayer_whenEachIncrementsUnderTheLock_thenNoLostUpdateAndUniqueEpochs() throws Exception {
        int servers = 6, rounds = 5;
        List<Long> epochs = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(servers);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (int s = 0; s < servers; s++) {
                HandoffEngine engine = real("srv-" + s);
                runs.add(pool.submit(() -> {
                    for (int r = 0; r < rounds; r++) {
                        HandoffEngine.Acquired got = (HandoffEngine.Acquired) engine.acquire(player, 45_000, 30_000, false);
                        epochs.add(got.epoch());
                        int count = store.row(player, "test", "counter")
                                .map(row -> Integer.parseInt(new String(row.payload(), StandardCharsets.UTF_8))).orElse(0);
                        byte[] next = Integer.toString(count + 1).getBytes(StandardCharsets.UTF_8);
                        assertEquals(HandoffStore.SaveOutcome.SAVED, store.save(player, engine.serverId(), got.epoch(),
                                List.of(new HandoffStore.SectionWrite("test", "counter", 1, 0, "t", next)), true, 45_000));
                    }
                    return null;
                }));
            }
            for (Future<?> run : runs) run.get(120, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        int total = servers * rounds;
        assertEquals(Integer.toString(total), new String(store.row(player, "test", "counter").orElseThrow().payload(), StandardCharsets.UTF_8));
        Set<Long> distinct = new TreeSet<>(epochs);
        assertEquals(total, distinct.size(), "every acquisition has its own fencing epoch");
        assertEquals(1L, ((TreeSet<Long>) distinct).first());
        assertEquals((long) total, ((TreeSet<Long>) distinct).last());
    }
}
