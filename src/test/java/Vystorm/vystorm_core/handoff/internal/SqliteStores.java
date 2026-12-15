package Vystorm.vystorm_core.handoff.internal;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.logging.Logger;

/** Embedded SQLite as a stand-in for the shared MySQL database in hand-off tests. */
final class SqliteStores {
    static final JdbcHandoffStore.Dialect SQLITE = new JdbcHandoffStore.Dialect() {
        @Override public String nowQuery() { return "SELECT CAST((julianday('now') - 2440587.5) * 86400000.0 AS INTEGER)"; }
        @Override public String tableOptions() { return ""; }
        @Override public void migrate(DataSource dataSource, List<String> ddl) throws SQLException {
            try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
                for (String statement : ddl) {
                    // no SchemaMigrator here: steps run on every migrate, so tolerate the ones already applied
                    try { s.execute(statement); }
                    catch (SQLException applied) { if (!String.valueOf(applied.getMessage()).matches("(?s).*(duplicate column|already exists).*")) throw applied; }
                }
            }
        }
    };

    private SqliteStores() {}

    static JdbcHandoffStore store(Path file) throws SQLException {
        JdbcHandoffStore store = new JdbcHandoffStore(dataSource(file), SQLITE, "vcore_player_lock", "vcore_player_data");
        store.migrate();
        return store;
    }

    static DataSource dataSource(Path file) {
        String url = "jdbc:sqlite:" + file.toAbsolutePath().toString().replace('\\', '/');
        return new DataSource() {
            @Override public Connection getConnection() throws SQLException {
                Properties props = new Properties();
                props.setProperty("busy_timeout", "20000");
                return DriverManager.getConnection(url, props);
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
}
