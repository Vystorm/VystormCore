package Vystorm.vystorm_core.handoff.internal;

import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Database side of the hand-off: one lock row per player and one data row per player and section. All times are
 * database time in epoch milliseconds ({@link #now()}), never the clock of a server.
 *
 * <p>Lock rows carry two counters: {@code epoch} is the fencing token of the owner (changes only when a server takes
 * the player), {@code rev} changes on every write of the row, so a compare-and-set on {@code rev} fails when anyone
 * touched the row after it was read.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public interface HandoffStore {
    /** Lock states as stored. */
    String ONLINE = "ONLINE";
    String SAVING = "SAVING";
    String FREE = "FREE";

    record LockRow(String server, long epoch, long rev, long until, String state) {
        public boolean free() { return FREE.equals(state); }
    }

    /** One stored section. */
    record StoredRow(String owner, String section, int schema, int dataVersion, String writer, long epoch, byte[] payload) {
        public String id() { return owner + ":" + section; }
    }

    /** One section to write. */
    record SectionWrite(String owner, String section, int schema, int dataVersion, String writer, byte[] payload) {
        public String id() { return owner + ":" + section; }
    }

    enum SaveOutcome { SAVED, FENCED }

    /** Creates the tables if missing. */
    void migrate() throws SQLException;

    long now() throws SQLException;

    Optional<LockRow> lock(UUID player) throws SQLException;

    /** Inserts a first lock row (epoch 1); false when a row already exists (lost race). */
    boolean insertLock(UUID player, String server, long leaseMillis) throws SQLException;

    /** Takes the lock with {@code epoch + 1} if the row still has {@code expectedRev}; false otherwise. */
    boolean takeLock(UUID player, LockRow seen, String server, long leaseMillis) throws SQLException;

    /** Every stored section of a player. */
    List<StoredRow> rows(UUID player) throws SQLException;

    /** One stored section. */
    Optional<StoredRow> row(UUID player, String owner, String section) throws SQLException;

    /**
     * Writes sections in one transaction, only while this server still owns the lock with {@code epoch} (fencing),
     * renews the lease, and releases the lock in the same transaction when {@code release} is set.
     */
    SaveOutcome save(UUID player, String server, long epoch, Collection<SectionWrite> writes, boolean release, long leaseMillis)
            throws SQLException;

    /** Renews the lease of every given player; returns those whose lock is no longer ours (taken or released). */
    Set<UUID> renew(String server, Map<UUID, Long> epochs, long leaseMillis) throws SQLException;

    /** Releases one lock if still ours. */
    boolean release(UUID player, String server, long epoch) throws SQLException;

    /** Releases every lock this server still holds (start after a crash, clean stop). */
    int releaseAll(String server) throws SQLException;

    /**
     * Marks a player held by another server as wanted by {@code server} (no effect on a free row or one held by
     * {@code server} itself; the row's rev is not changed). Every change of hands clears it.
     */
    void want(UUID player, String server) throws SQLException;

    /** Players this server holds that another server is waiting for. */
    Set<UUID> wanted(String server) throws SQLException;
}
