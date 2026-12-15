package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core.database.SchemaMigrator;

import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@link HandoffStore} over JDBC. Production uses MySQL/MariaDB (Core's shared pool, tables {@code vcore_player_lock}
 * and {@code vcore_player_data}); the SQL is kept to what MySQL and SQLite share, so tests run against an embedded
 * SQLite file. Only the database clock and the table options differ ({@link Dialect}).
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class JdbcHandoffStore implements HandoffStore {
    /** The few places where MySQL and other engines differ. */
    public interface Dialect {
        /** One-column query that returns the database time in epoch milliseconds. */
        String nowQuery();

        /** Appended to CREATE TABLE. */
        String tableOptions();

        /** Applies the schema; MySQL goes through {@link SchemaMigrator}. */
        void migrate(DataSource dataSource, List<String> ddl) throws SQLException;

        Dialect MYSQL = new Dialect() {
            // Pure arithmetic on the UTC time: UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) goes through a local DATETIME of the
            // session time zone and is an hour off while the clock repeats an hour at the end of daylight saving time.
            @Override public String nowQuery() { return "SELECT TIMESTAMPDIFF(MICROSECOND, '1970-01-01 00:00:00', UTC_TIMESTAMP(6)) DIV 1000"; }
            @Override public String tableOptions() { return " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"; }
            @Override public void migrate(DataSource dataSource, List<String> ddl) throws SQLException {
                SchemaMigrator migrator = new SchemaMigrator(OWNER);
                for (int i = 0; i < ddl.size(); i++) migrator.step(i + 1, ddl.get(i));
                migrator.migrate(dataSource);
            }
        };
    }

    /** Table prefix (SchemaMigrator owner). */
    public static final String OWNER = "vcore";

    private final DataSource dataSource;
    private final Dialect dialect;
    private final String lockTable;
    private final String dataTable;

    public JdbcHandoffStore(DataSource dataSource, Dialect dialect, String lockTable, String dataTable) {
        this.dataSource = dataSource;
        this.dialect = dialect;
        this.lockTable = lockTable;
        this.dataTable = dataTable;
    }

    /** Statements of schema version 1, 2 ... in order. */
    public List<String> ddl() {
        return List.of(
                "CREATE TABLE IF NOT EXISTS " + lockTable + " (player BINARY(16) NOT NULL PRIMARY KEY, server VARCHAR(64) NOT NULL,"
                        + " epoch BIGINT NOT NULL, rev BIGINT NOT NULL, until_ms BIGINT NOT NULL, state VARCHAR(8) NOT NULL,"
                        + " updated BIGINT NOT NULL)" + dialect.tableOptions(),
                "CREATE TABLE IF NOT EXISTS " + dataTable + " (player BINARY(16) NOT NULL, owner VARCHAR(64) NOT NULL,"
                        + " section VARCHAR(64) NOT NULL, schema_version INT NOT NULL, data_version INT NOT NULL,"
                        + " writer VARCHAR(96) NOT NULL, epoch BIGINT NOT NULL, payload MEDIUMBLOB NOT NULL, updated BIGINT NOT NULL,"
                        + " PRIMARY KEY (player, owner, section))" + dialect.tableOptions(),
                // 0.88.0 (network test): a waiting server asks the owner to hand the player over (no hub needed)
                "ALTER TABLE " + lockTable + " ADD COLUMN wanted VARCHAR(64) NULL",
                "CREATE INDEX " + lockTable + "_server ON " + lockTable + " (server)");
    }

    @Override public void migrate() throws SQLException { dialect.migrate(dataSource, ddl()); }

    @Override public long now() throws SQLException {
        try (Connection c = dataSource.getConnection()) { return now(c); }
    }

    private long now(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(dialect.nowQuery())) {
            if (!r.next()) throw new SQLException("database time query returned no row");
            return r.getLong(1);
        }
    }

    @Override public Optional<LockRow> lock(UUID player) throws SQLException {
        try (Connection c = dataSource.getConnection()) { return lock(c, player); }
    }

    private Optional<LockRow> lock(Connection c, UUID player) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT server, epoch, rev, until_ms, state FROM " + lockTable + " WHERE player = ?")) {
            s.setBytes(1, bytes(player));
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new LockRow(r.getString(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getString(5)));
            }
        }
    }

    @Override public boolean insertLock(UUID player, String server, long leaseMillis) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            long now = now(c);
            try (PreparedStatement s = c.prepareStatement("INSERT INTO " + lockTable
                    + " (player, server, epoch, rev, until_ms, state, updated) VALUES (?, ?, 1, 1, ?, ?, ?)")) {
                s.setBytes(1, bytes(player));
                s.setString(2, server);
                s.setLong(3, now + leaseMillis);
                s.setString(4, ONLINE);
                s.setLong(5, now);
                return s.executeUpdate() == 1;
            } catch (SQLException duplicate) {
                // Another server inserted first: the row exists now. Anything else is a real failure.
                if (lock(c, player).isPresent()) return false;
                throw duplicate;
            }
        }
    }

    @Override public boolean takeLock(UUID player, LockRow seen, String server, long leaseMillis) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            long now = now(c);
            try (PreparedStatement s = c.prepareStatement("UPDATE " + lockTable
                    + " SET server = ?, epoch = ?, rev = rev + 1, until_ms = ?, state = ?, updated = ?, wanted = NULL WHERE player = ? AND rev = ?")) {
                s.setString(1, server);
                s.setLong(2, seen.epoch() + 1);
                s.setLong(3, now + leaseMillis);
                s.setString(4, ONLINE);
                s.setLong(5, now);
                s.setBytes(6, bytes(player));
                s.setLong(7, seen.rev());
                return s.executeUpdate() == 1;
            }
        }
    }

    @Override public List<StoredRow> rows(UUID player) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT owner, section, schema_version, data_version, writer, epoch, payload FROM "
                     + dataTable + " WHERE player = ?")) {
            s.setBytes(1, bytes(player));
            List<StoredRow> rows = new ArrayList<>();
            try (ResultSet r = s.executeQuery()) { while (r.next()) rows.add(row(r)); }
            return rows;
        }
    }

    @Override public Optional<StoredRow> row(UUID player, String owner, String section) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT owner, section, schema_version, data_version, writer, epoch, payload FROM "
                     + dataTable + " WHERE player = ? AND owner = ? AND section = ?")) {
            s.setBytes(1, bytes(player));
            s.setString(2, owner);
            s.setString(3, section);
            try (ResultSet r = s.executeQuery()) { return r.next() ? Optional.of(row(r)) : Optional.empty(); }
        }
    }

    private static StoredRow row(ResultSet r) throws SQLException {
        return new StoredRow(r.getString(1), r.getString(2), r.getInt(3), r.getInt(4), r.getString(5), r.getLong(6), r.getBytes(7));
    }

    @Override public SaveOutcome save(UUID player, String server, long epoch, Collection<SectionWrite> writes, boolean release,
                                      long leaseMillis) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            boolean autoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                long now = now(c);
                byte[] id = bytes(player);
                // Fencing: this row lock is held until commit, so no other server can take the player in between.
                try (PreparedStatement fence = c.prepareStatement("UPDATE " + lockTable
                        + " SET until_ms = ?, rev = rev + 1, updated = ? WHERE player = ? AND server = ? AND epoch = ? AND state <> ?")) {
                    fence.setLong(1, now + leaseMillis);
                    fence.setLong(2, now);
                    fence.setBytes(3, id);
                    fence.setString(4, server);
                    fence.setLong(5, epoch);
                    fence.setString(6, FREE);
                    if (fence.executeUpdate() != 1) {
                        c.rollback();
                        return SaveOutcome.FENCED;
                    }
                }
                for (SectionWrite write : writes) upsert(c, id, epoch, now, write);
                if (release) {
                    try (PreparedStatement free = c.prepareStatement("UPDATE " + lockTable
                            + " SET state = ?, until_ms = ?, rev = rev + 1, updated = ?, wanted = NULL WHERE player = ? AND epoch = ?")) {
                        free.setString(1, FREE);
                        free.setLong(2, now);
                        free.setLong(3, now);
                        free.setBytes(4, id);
                        free.setLong(5, epoch);
                        free.executeUpdate();
                    }
                }
                c.commit();
                return SaveOutcome.SAVED;
            } catch (SQLException | RuntimeException failure) {
                try { c.rollback(); } catch (SQLException ignored) { }
                throw failure;
            } finally {
                try { c.setAutoCommit(autoCommit); } catch (SQLException ignored) { }
            }
        }
    }

    private void upsert(Connection c, byte[] id, long epoch, long now, SectionWrite write) throws SQLException {
        boolean exists;
        try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM " + dataTable + " WHERE player = ? AND owner = ? AND section = ?")) {
            s.setBytes(1, id);
            s.setString(2, write.owner());
            s.setString(3, write.section());
            try (ResultSet r = s.executeQuery()) { exists = r.next(); }
        }
        String sql = exists
                ? "UPDATE " + dataTable + " SET schema_version = ?, data_version = ?, writer = ?, epoch = ?, payload = ?, updated = ?"
                        + " WHERE player = ? AND owner = ? AND section = ?"
                : "INSERT INTO " + dataTable + " (schema_version, data_version, writer, epoch, payload, updated, player, owner, section)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setInt(1, write.schema());
            s.setInt(2, write.dataVersion());
            s.setString(3, write.writer());
            s.setLong(4, epoch);
            s.setBytes(5, write.payload());
            s.setLong(6, now);
            s.setBytes(7, id);
            s.setString(8, write.owner());
            s.setString(9, write.section());
            s.executeUpdate();
        }
    }

    @Override public Set<UUID> renew(String server, Map<UUID, Long> epochs, long leaseMillis) throws SQLException {
        Set<UUID> lost = new HashSet<>();
        if (epochs.isEmpty()) return lost;
        try (Connection c = dataSource.getConnection()) {
            long now = now(c);
            // One statement per player: batched UPDATE counts are not reliable with every driver setting.
            try (PreparedStatement s = c.prepareStatement("UPDATE " + lockTable
                    + " SET until_ms = ?, rev = rev + 1, updated = ? WHERE player = ? AND server = ? AND epoch = ? AND state <> ?")) {
                for (Map.Entry<UUID, Long> entry : epochs.entrySet()) {
                    s.setLong(1, now + leaseMillis);
                    s.setLong(2, now);
                    s.setBytes(3, bytes(entry.getKey()));
                    s.setString(4, server);
                    s.setLong(5, entry.getValue());
                    s.setString(6, FREE);
                    if (s.executeUpdate() != 1) lost.add(entry.getKey());
                }
            }
        }
        return lost;
    }

    @Override public boolean release(UUID player, String server, long epoch) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            long now = now(c);
            try (PreparedStatement s = c.prepareStatement("UPDATE " + lockTable
                    + " SET state = ?, until_ms = ?, rev = rev + 1, updated = ?, wanted = NULL WHERE player = ? AND server = ? AND epoch = ? AND state <> ?")) {
                s.setString(1, FREE);
                s.setLong(2, now);
                s.setLong(3, now);
                s.setBytes(4, bytes(player));
                s.setString(5, server);
                s.setLong(6, epoch);
                s.setString(7, FREE);
                return s.executeUpdate() == 1;
            }
        }
    }

    @Override public int releaseAll(String server) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            long now = now(c);
            try (PreparedStatement s = c.prepareStatement("UPDATE " + lockTable
                    + " SET state = ?, until_ms = ?, rev = rev + 1, updated = ?, wanted = NULL WHERE server = ? AND state <> ?")) {
                s.setString(1, FREE);
                s.setLong(2, now);
                s.setLong(3, now);
                s.setString(4, server);
                s.setString(5, FREE);
                return s.executeUpdate();
            }
        }
    }

    @Override public void want(UUID player, String server) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("UPDATE " + lockTable + " SET wanted = ? WHERE player = ? AND state <> ? AND server <> ?")) {
            s.setString(1, server);
            s.setBytes(2, bytes(player));
            s.setString(3, FREE);
            s.setString(4, server);
            s.executeUpdate();
        }
    }

    @Override public Set<UUID> wanted(String server) throws SQLException {
        Set<UUID> players = new HashSet<>();
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT player FROM " + lockTable + " WHERE server = ? AND state <> ? AND wanted IS NOT NULL")) {
            s.setString(1, server);
            s.setString(2, FREE);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) { ByteBuffer b = ByteBuffer.wrap(r.getBytes(1)); players.add(new UUID(b.getLong(), b.getLong())); }
            }
        }
        return players;
    }

    static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
