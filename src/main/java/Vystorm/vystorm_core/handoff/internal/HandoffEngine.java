package Vystorm.vystorm_core.handoff.internal;

import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * The lock rules without Bukkit: who may take a player, waiting with backoff, take-over of expired or (on timeout)
 * stuck locks. All lock times are database times; the local clock only bounds how long this server waits.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class HandoffEngine {
    /** What to do with the lock row as it was read. */
    public enum Decision {
        /** No row: insert one with epoch 1. */
        INSERT,
        /** Released by its owner. */
        TAKE_FREE,
        /** Held under this server's own id (left over from a crash or a restart of this server). */
        TAKE_OWN,
        /** The owner stopped renewing (crash, hang, lost database). */
        TAKE_EXPIRED,
        /** Still held, but this server waited long enough and the policy says take over. */
        TAKE_FORCED,
        /** Still held by another server. */
        WAIT
    }

    /** Pure rule, see {@link Decision}. */
    public static Decision decide(Optional<HandoffStore.LockRow> row, String me, long dbNow, boolean waitedOut) {
        if (row.isEmpty()) return Decision.INSERT;
        HandoffStore.LockRow lock = row.get();
        if (lock.free()) return Decision.TAKE_FREE;
        if (lock.server().equals(me)) return Decision.TAKE_OWN;
        if (lock.until() <= dbNow) return Decision.TAKE_EXPIRED;
        if (waitedOut) return Decision.TAKE_FORCED;
        return Decision.WAIT;
    }

    /** Result of {@link #acquire}. */
    public sealed interface Acquire permits Acquired, Held {}

    /**
     * This server owns the player now.
     *
     * @param epoch    fencing token for every write until release
     * @param previous server that held the row before (empty for a first row)
     * @param how      which rule allowed it
     */
    public record Acquired(long epoch, Optional<String> previous, Decision how) implements Acquire {
        /** True when the previous owner did not release (its unsaved changes are lost). */
        public boolean tookOver() { return how == Decision.TAKE_EXPIRED || how == Decision.TAKE_FORCED; }
    }

    /** Another server still holds the player after the whole wait. */
    public record Held(String server, String state) implements Acquire {}

    /** Sleeps between polls; tests replace it. */
    @FunctionalInterface
    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    static final long FIRST_DELAY = 50, MAX_DELAY = 500;
    /** An expired lease must stay unchanged this long before it is taken (its owner may be saving right now). */
    static final long EXPIRED_CONFIRM_MILLIS = 2_000;
    private static final int MAX_RACES = 64;

    private final HandoffStore store;
    private final String me;
    private final LongSupplier localClock;
    private final Sleeper sleeper;
    private final long expiredConfirmMillis;

    public HandoffEngine(HandoffStore store, String me, LongSupplier localClock, Sleeper sleeper) {
        this(store, me, localClock, sleeper, EXPIRED_CONFIRM_MILLIS);
    }

    public HandoffEngine(HandoffStore store, String me, LongSupplier localClock, Sleeper sleeper, long expiredConfirmMillis) {
        this.expiredConfirmMillis = Math.max(0, expiredConfirmMillis);
        this.store = store;
        this.me = me;
        this.localClock = localClock;
        this.sleeper = sleeper;
    }

    public String serverId() { return me; }

    public HandoffStore store() { return store; }

    /**
     * Takes the player's lock, waiting up to {@code waitMillis} while another server holds it (polls start at 50 ms
     * and back off to 500 ms). After the wait the lock is taken anyway when {@code forceAfterWait}, else {@link Held}.
     *
     * @throws SQLException         database failure (the caller fails closed)
     * @throws InterruptedException the waiting thread was interrupted
     */
    public Acquire acquire(UUID player, long leaseMillis, long waitMillis, boolean forceAfterWait)
            throws SQLException, InterruptedException {
        return acquire(player, leaseMillis, waitMillis, forceAfterWait, false);
    }

    /**
     * As {@link #acquire(UUID, long, long, boolean)}; with {@code askOwner} a held row is marked as wanted once
     * ({@link HandoffStore#want}), so its owner hands the player over without the proxy's switch signal. Only an
     * arriving player asks (login, switch preload), never a reclaim, retry or offline edit.
     */
    public Acquire acquire(UUID player, long leaseMillis, long waitMillis, boolean forceAfterWait, boolean askOwner)
            throws SQLException, InterruptedException {
        long deadline = localClock.getAsLong() + Math.max(0, waitMillis);
        long delay = FIRST_DELAY;
        int races = 0;
        boolean waitedOut = false;
        long expiredRev = Long.MIN_VALUE, expiredSince = 0;
        boolean asked = false;
        while (true) {
            long now = store.now();
            Optional<HandoffStore.LockRow> row = store.lock(player);
            Decision decision = decide(row, me, now, waitedOut);
            switch (decision) {
                case INSERT -> {
                    if (store.insertLock(player, me, leaseMillis)) return new Acquired(1, Optional.empty(), decision);
                }
                case TAKE_EXPIRED -> {
                    // Confirm first: an owner that is alive but could not write (database down) saves and releases
                    // the moment the database is back; taking its row at that moment would lose its last changes.
                    HandoffStore.LockRow seen = row.orElseThrow();
                    if (seen.rev() != expiredRev) { expiredRev = seen.rev(); expiredSince = localClock.getAsLong(); }
                    long left = expiredSince + expiredConfirmMillis - localClock.getAsLong();
                    if (left > 0) { sleeper.sleep(Math.min(250, left)); continue; }
                    if (store.takeLock(player, seen, me, leaseMillis))
                        return new Acquired(seen.epoch() + 1, Optional.of(seen.server()), decision);
                }
                case TAKE_FREE, TAKE_OWN, TAKE_FORCED -> {
                    HandoffStore.LockRow seen = row.orElseThrow();
                    if (store.takeLock(player, seen, me, leaseMillis))
                        return new Acquired(seen.epoch() + 1, Optional.of(seen.server()), decision);
                }
                case WAIT -> {
                    if (askOwner && !asked) { asked = true; store.want(player, me); }
                    if (localClock.getAsLong() >= deadline) {
                        if (!forceAfterWait) return new Held(row.get().server(), row.get().state());
                        waitedOut = true;
                        continue;
                    }
                    sleeper.sleep(Math.min(delay, Math.max(1, deadline - localClock.getAsLong())));
                    delay = Math.min(MAX_DELAY, delay * 2);
                    continue;
                }
            }
            // Lost a compare-and-set race: read again at once, but never forever.
            if (++races > MAX_RACES) throw new SQLException("lock of " + player + " changed " + MAX_RACES + " times while taking it");
        }
    }
}
