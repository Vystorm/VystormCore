package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core.database.SchemaMigrator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The hand-off store against a real local MariaDB/MySQL (InnoDB, Connector/J): schema via SchemaMigrator, database
 * time, and fencing under concurrent servers. Runs only with VYSTORM_TEST_DB_HOST/PORT/NAME/USER/PASSWORD set to a
 * local throw-away database (like SharedDatabaseIntegrationTest); it drops and creates its own two tables there.
 */
class JdbcHandoffStoreMariaDbTest {
    private static final String HOST = System.getenv("VYSTORM_TEST_DB_HOST");
    private static final String LOCK = "vcoreit_player_lock", DATA = "vcoreit_player_data";
    private DataSource ds;

    @BeforeEach void setUp() throws SQLException {
        assumeTrue(HOST != null && !HOST.isBlank(), "VYSTORM_TEST_DB_HOST not set");
        assumeTrue(HOST.equals("127.0.0.1") || HOST.equals("localhost") || HOST.equals("::1"), "only local test databases");
        String url = "jdbc:mysql://" + HOST + ":" + System.getenv().getOrDefault("VYSTORM_TEST_DB_PORT", "3306") + "/"
                + System.getenv("VYSTORM_TEST_DB_NAME") + "?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        Properties props = new Properties();
        props.setProperty("user", System.getenv("VYSTORM_TEST_DB_USER"));
        props.setProperty("password", System.getenv().getOrDefault("VYSTORM_TEST_DB_PASSWORD", ""));
        ds = dataSource(url, props, null);
        dropTables();
    }

    @AfterEach void tearDown() throws SQLException { if (ds != null) dropTables(); }

    private void dropTables() throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS " + LOCK);
            s.execute("DROP TABLE IF EXISTS " + DATA);
            s.execute("CREATE TABLE IF NOT EXISTS " + SchemaMigrator.VERSION_TABLE + " (owner VARCHAR(64) PRIMARY KEY, version INT NOT NULL, updated BIGINT NOT NULL)");
            s.execute("DELETE FROM " + SchemaMigrator.VERSION_TABLE + " WHERE owner = 'vcoreit'");
        } catch (SQLException tableShapeDiffers) {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
                s.execute("DELETE FROM " + SchemaMigrator.VERSION_TABLE + " WHERE owner = 'vcoreit'");
            }
        }
    }

    private JdbcHandoffStore store(DataSource source) throws SQLException {
        JdbcHandoffStore.Dialect mysql = new JdbcHandoffStore.Dialect() {   // MYSQL with its own SchemaMigrator owner
            @Override public String nowQuery() { return JdbcHandoffStore.Dialect.MYSQL.nowQuery(); }
            @Override public String tableOptions() { return JdbcHandoffStore.Dialect.MYSQL.tableOptions(); }
            @Override public void migrate(DataSource d, List<String> ddl) throws SQLException {
                SchemaMigrator m = new SchemaMigrator("vcoreit");
                for (int i = 0; i < ddl.size(); i++) m.step(i + 1, ddl.get(i));
                m.migrate(d);
            }
        };
        JdbcHandoffStore store = new JdbcHandoffStore(source, mysql, LOCK, DATA);
        store.migrate();
        return store;
    }

    @Test void givenRealDatabase_whenMigratedTwice_thenInnoDbTablesAndOneVersion() throws SQLException {
        store(ds);
        store(ds);
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            try (ResultSet r = s.executeQuery("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('" + LOCK + "','" + DATA + "')")) {
                int n = 0;
                while (r.next()) { assertEquals("InnoDB", r.getString(1)); n++; }
                assertEquals(2, n);
            }
            try (ResultSet r = s.executeQuery("SELECT version FROM " + SchemaMigrator.VERSION_TABLE + " WHERE owner = 'vcoreit'")) {
                assertTrue(r.next());
                assertEquals(store(ds).ddl().size(), r.getInt(1));
            }
        }
    }

    @Test void givenRealDatabase_whenAskedForTheTime_thenItIsTheEpochClock() throws SQLException {
        long before = System.currentTimeMillis();
        long db = store(ds).now();
        long after = System.currentTimeMillis();
        assertTrue(db >= before - 2_000 && db <= after + 2_000, "database time " + db + " vs local " + before);
    }

    // Found in the live network test 2026-12-14: UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) turns the current time into a
    // local DATETIME of the session time zone and back. In the hour that repeats when daylight saving time ends both
    // readings of 02:30 give the same number, so the database clock jumped by an hour (leases looked expired or held).
    @Test void givenSessionInAnyTimeZone_whenTheClockIsInTheRepeatedHour_thenDatabaseTimeIsStillExact() throws SQLException {
        long[] seconds = {
                1792888200L,   // 2026-10-25 00:30 UTC: 02:30 CEST, first pass of the repeated hour in Central Europe
                1792891800L,   // 2026-10-25 01:30 UTC: 02:30 CET, second pass
                1777770000L,   // a summer day
                1796000000L,   // a winter day
                1806886800L,   // 2027-04-04 (around a southern-hemisphere change)
                1793516400L    // 2026-11-01 (North American change)
        };
        for (String zone : new String[] {"SYSTEM", "+00:00", "+05:30", "-08:00"}) {
            for (long second : seconds) {
                long fixed = second;
                DataSource frozen = dataSource(null, null, c -> {
                    try (Statement s = c.createStatement()) {
                        s.execute("SET time_zone = '" + zone + "'");
                        s.execute("SET timestamp = " + fixed + ".25");
                    }
                });
                JdbcHandoffStore store = new JdbcHandoffStore(frozen, JdbcHandoffStore.Dialect.MYSQL, LOCK, DATA);
                assertEquals(second * 1000 + 250, store.now(), "zone " + zone + ", second " + second);
            }
        }
    }

    @Test void givenTwoServersFightingOverOnePlayer_whenEachSavesAnIncrement_thenNoUpdateIsLost() throws Exception {
        JdbcHandoffStore store = store(ds);
        UUID player = UUID.randomUUID();
        AtomicInteger saved = new AtomicInteger(), fenced = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (String server : new String[] {"a", "b", "c", "d"}) {
                HandoffEngine engine = new HandoffEngine(store, server, System::currentTimeMillis, Thread::sleep);
                runs.add(pool.submit(() -> {
                    for (int i = 0; i < 40; i++) {
                        HandoffEngine.Acquire got = engine.acquire(player, 30_000, 5_000, false);
                        if (!(got instanceof HandoffEngine.Acquired lock)) continue;
                        Optional<HandoffStore.StoredRow> row = store.row(player, "it", "count");
                        int count = row.map(r -> Integer.parseInt(new String(r.payload(), StandardCharsets.UTF_8))).orElse(0);
                        byte[] next = String.valueOf(count + 1).getBytes(StandardCharsets.UTF_8);
                        HandoffStore.SaveOutcome outcome = store.save(player, server, lock.epoch(),
                                List.of(new HandoffStore.SectionWrite("it", "count", 1, 0, "test", next)), true, 30_000);
                        (outcome == HandoffStore.SaveOutcome.SAVED ? saved : fenced).incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> run : runs) run.get();
        } finally {
            pool.shutdownNow();
        }
        int stored = Integer.parseInt(new String(store.row(player, "it", "count").orElseThrow().payload(), StandardCharsets.UTF_8));
        assertEquals(saved.get(), stored, "every saved increment is in the row (fenced: " + fenced.get() + ")");
        assertEquals(0, fenced.get(), "nobody took a held lock: no save was fenced");
        assertEquals(stored + 0L, store.lock(player).orElseThrow().epoch(), "one epoch per acquisition");
        assertTrue(store.lock(player).orElseThrow().free());
    }

    private DataSource dataSource(String urlOrNull, Properties propsOrNull, SqlSetup setup) {
        DataSource base = ds;
        return new DataSource() {
            @Override public Connection getConnection() throws SQLException {
                Connection c = base == null ? DriverManager.getConnection(urlOrNull, propsOrNull) : base.getConnection();
                if (setup != null) setup.apply(c);
                return c;
            }
            @Override public Connection getConnection(String user, String password) throws SQLException { return getConnection(); }
            @Override public PrintWriter getLogWriter() { return null; }
            @Override public void setLogWriter(PrintWriter out) { }
            @Override public void setLoginTimeout(int seconds) { }
            @Override public int getLoginTimeout() { return 0; }
            @Override public Logger getParentLogger() { return Logger.getGlobal(); }
            @Override public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("no wrapper"); }
            @Override public boolean isWrapperFor(Class<?> iface) { return false; }
        };
    }

    @FunctionalInterface private interface SqlSetup { void apply(Connection c) throws SQLException; }
}
