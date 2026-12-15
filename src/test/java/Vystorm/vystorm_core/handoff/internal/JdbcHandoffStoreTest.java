package Vystorm.vystorm_core.handoff.internal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JdbcHandoffStoreTest {
    @TempDir Path dir;
    private JdbcHandoffStore store;
    private final UUID player = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @BeforeEach void setUp() throws Exception { store = SqliteStores.store(dir.resolve("db.sqlite")); }

    private static HandoffStore.SectionWrite write(String section, String value) {
        return new HandoffStore.SectionWrite("skills", section, 1, 4189, "test", value.getBytes(StandardCharsets.UTF_8));
    }

    @Test void givenNewTables_whenMigratedTwice_thenNothingBreaks() throws Exception {
        store.migrate();
        assertTrue(store.lock(player).isEmpty());
        assertTrue(store.rows(player).isEmpty());
    }

    // Live network test 2026-12-14, proxy hub off: the old server only saved on quit, which Velocity sends after the
    // new server's login, so every switch waited the full wait-seconds and was a forced take-over (changes since the
    // last autosave lost). A waiting server now marks the row as wanted; the owner sees it in the database and hands
    // the player over as on the proxy's switch signal.
    @Test void givenHeldRow_whenWanted_thenOwnerSeesItUntilTheLockChangesHands() throws Exception {
        assertTrue(store.insertLock(player, "a", 45_000));
        long rev = store.lock(player).orElseThrow().rev();
        store.want(player, "b");
        assertEquals(rev, store.lock(player).orElseThrow().rev(), "asking does not disturb compare-and-set");
        assertEquals(Set.of(player), store.wanted("a"));
        assertEquals(Set.of(), store.wanted("b"));
        assertTrue(store.release(player, "a", 1));
        assertEquals(Set.of(), store.wanted("a"), "released: nobody needs to hand him over");
        store.want(player, "b");
        assertEquals(Set.of(), store.wanted("a"), "a free row is not asked for");
        assertTrue(store.takeLock(player, store.lock(player).orElseThrow(), "a", 45_000));
        store.want(player, "a");
        assertEquals(Set.of(), store.wanted("a"), "the owner never asks itself");
        store.want(player, "b");
        assertTrue(store.takeLock(player, store.lock(player).orElseThrow(), "b", 45_000));
        assertEquals(Set.of(), store.wanted("b"), "a new owner starts without a request");
        store.want(player, "c");
        assertEquals(HandoffStore.SaveOutcome.SAVED, store.save(player, "b", 3, List.of(write("x", "1")), true, 45_000));
        assertEquals(Set.of(), store.wanted("b"));
    }

    @Test void givenDatabaseTime_whenRead_thenCloseToNow() throws Exception {
        assertTrue(Math.abs(store.now() - System.currentTimeMillis()) < 5_000);
    }

    @Test void givenNoRow_whenInsertedTwice_thenSecondLosesTheRace() throws Exception {
        assertTrue(store.insertLock(player, "a", 45_000));
        assertFalse(store.insertLock(player, "b", 45_000));
        HandoffStore.LockRow row = store.lock(player).orElseThrow();
        assertEquals("a", row.server());
        assertEquals(1, row.epoch());
        assertEquals(HandoffStore.ONLINE, row.state());
    }

    @Test void givenSeenRow_whenRowChangedMeanwhile_thenCompareAndSetFails() throws Exception {
        store.insertLock(player, "a", 45_000);
        HandoffStore.LockRow seen = store.lock(player).orElseThrow();
        // the owner renews: rev changes, epoch does not
        assertTrue(store.renew("a", Map.of(player, 1L), 45_000).isEmpty());
        assertFalse(store.takeLock(player, seen, "b", 45_000), "a stale read must not take the lock");
        HandoffStore.LockRow fresh = store.lock(player).orElseThrow();
        assertTrue(store.takeLock(player, fresh, "b", 45_000));
        assertEquals(2, store.lock(player).orElseThrow().epoch());
        assertEquals("b", store.lock(player).orElseThrow().server());
    }

    @Test void givenOwner_whenSavedWithRelease_thenRowsStoredAndLockFree() throws Exception {
        store.insertLock(player, "a", 45_000);
        assertEquals(HandoffStore.SaveOutcome.SAVED, store.save(player, "a", 1, List.of(write("levels", "v1")), false, 45_000));
        assertEquals(HandoffStore.SaveOutcome.SAVED, store.save(player, "a", 1, List.of(write("levels", "v2"), write("xp", "7")), true, 45_000));
        List<HandoffStore.StoredRow> rows = store.rows(player);
        assertEquals(2, rows.size());
        HandoffStore.StoredRow levels = store.row(player, "skills", "levels").orElseThrow();
        assertEquals("v2", new String(levels.payload(), StandardCharsets.UTF_8));
        assertEquals(4189, levels.dataVersion());
        assertEquals(1, levels.epoch());
        assertTrue(store.lock(player).orElseThrow().free());
    }

    @Test void givenStaleEpoch_whenSaving_thenFencedAndNothingWritten() throws Exception {
        store.insertLock(player, "a", 45_000);
        store.save(player, "a", 1, List.of(write("levels", "good")), false, 45_000);
        HandoffStore.LockRow seen = store.lock(player).orElseThrow();
        assertTrue(store.takeLock(player, seen, "b", 45_000)); // b took over (epoch 2)
        assertEquals(HandoffStore.SaveOutcome.FENCED, store.save(player, "a", 1, List.of(write("levels", "stale")), true, 45_000));
        assertEquals("good", new String(store.row(player, "skills", "levels").orElseThrow().payload(), StandardCharsets.UTF_8));
        HandoffStore.LockRow now = store.lock(player).orElseThrow();
        assertEquals("b", now.server());
        assertFalse(now.free(), "a stale writer must not release the new owner's lock");
    }

    @Test void givenReleasedLock_whenSavingAgain_thenFenced() throws Exception {
        store.insertLock(player, "a", 45_000);
        assertTrue(store.release(player, "a", 1));
        assertEquals(HandoffStore.SaveOutcome.FENCED, store.save(player, "a", 1, List.of(write("levels", "late")), false, 45_000));
        assertTrue(store.row(player, "skills", "levels").isEmpty());
        assertFalse(store.release(player, "a", 1), "second release is a no-op");
    }

    @Test void givenSeveralPlayers_whenRenewing_thenOnlyLostOnesReported() throws Exception {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID gone = UUID.fromString("00000000-0000-0000-0000-000000000003");
        store.insertLock(player, "a", 45_000);
        store.insertLock(other, "a", 45_000);
        store.insertLock(gone, "a", 45_000);
        store.takeLock(gone, store.lock(gone).orElseThrow(), "b", 45_000);
        Set<UUID> lost = store.renew("a", Map.of(player, 1L, other, 1L, gone, 1L), 45_000);
        assertEquals(Set.of(gone), lost);
    }

    @Test void givenLocksOfACrashedRun_whenReleasingAll_thenOnlyThatServersRowsAreFree() throws Exception {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        store.insertLock(player, "a", 45_000);
        store.insertLock(other, "b", 45_000);
        assertEquals(1, store.releaseAll("a"));
        assertTrue(store.lock(player).orElseThrow().free());
        assertFalse(store.lock(other).orElseThrow().free());
    }
}
