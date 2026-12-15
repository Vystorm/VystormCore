package Vystorm.vystorm_core.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * SchemaMigrator against a real local MariaDB/MySQL with several servers starting at once. Runs only with
 * VYSTORM_TEST_DB_HOST/PORT/NAME/USER/PASSWORD set to a local throw-away database (like SharedDatabaseIntegrationTest).
 */
class SchemaMigratorMariaDbTest {
    private static final String HOST = System.getenv("VYSTORM_TEST_DB_HOST");
    private static final String TABLE = "smit_items";
    private DataSource ds;

    @BeforeEach void setUp() throws SQLException {
        assumeTrue(HOST != null && !HOST.isBlank(), "VYSTORM_TEST_DB_HOST not set");
        assumeTrue(HOST.equals("127.0.0.1") || HOST.equals("localhost") || HOST.equals("::1"), "only local test databases");
        String url = "jdbc:mysql://" + HOST + ":" + System.getenv().getOrDefault("VYSTORM_TEST_DB_PORT", "3306") + "/"
                + System.getenv("VYSTORM_TEST_DB_NAME") + "?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        Properties props = new Properties();
        props.setProperty("user", System.getenv("VYSTORM_TEST_DB_USER"));
        props.setProperty("password", System.getenv().getOrDefault("VYSTORM_TEST_DB_PASSWORD", ""));
        ds = new DataSource() {
            @Override public Connection getConnection() throws SQLException { return DriverManager.getConnection(url, props); }
            @Override public Connection getConnection(String user, String password) throws SQLException { return getConnection(); }
            @Override public PrintWriter getLogWriter() { return null; }
            @Override public void setLogWriter(PrintWriter out) { }
            @Override public void setLoginTimeout(int seconds) { }
            @Override public int getLoginTimeout() { return 0; }
            @Override public Logger getParentLogger() { return Logger.getGlobal(); }
            @Override public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("no wrapper"); }
            @Override public boolean isWrapperFor(Class<?> iface) { return false; }
        };
        clean();
    }

    @AfterEach void tearDown() throws SQLException { if (ds != null) clean(); }

    private void clean() throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS " + TABLE);
            new SchemaMigrator("smit").currentVersion(ds); // creates the version table if missing
            s.execute("DELETE FROM " + SchemaMigrator.VERSION_TABLE + " WHERE owner = 'smit'");
        }
    }

    // Live network test 2026-12-14: two servers started together; both ran Core's new step "CREATE INDEX ..." and the
    // slower one failed with "Duplicate key name", which left its player hand-off off for the whole run. Steps that are
    // not idempotent (ALTER TABLE ADD COLUMN, the class's own example) must run once even when servers start at once.
    @Test void givenFourServersStartingAtOnce_whenMigrating_thenEveryStepRunsOnceAndAllSucceed() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> runs = new ArrayList<>();
            for (int i = 0; i < 4; i++) runs.add(pool.submit(() -> new SchemaMigrator("smit")
                    .step(1, c -> {
                        try (Statement s = c.createStatement()) { s.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " (id INT PRIMARY KEY)"); }
                        try { Thread.sleep(300); } catch (InterruptedException e) { throw new SQLException(e); }
                    })
                    .step(2, "ALTER TABLE " + TABLE + " ADD COLUMN name VARCHAR(32) NULL")
                    .step(3, "CREATE INDEX " + TABLE + "_name ON " + TABLE + " (name)")
                    .migrate(ds)));
            for (Future<Integer> run : runs) assertEquals(3, run.get());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(3, new SchemaMigrator("smit").currentVersion(ds));
    }
}
