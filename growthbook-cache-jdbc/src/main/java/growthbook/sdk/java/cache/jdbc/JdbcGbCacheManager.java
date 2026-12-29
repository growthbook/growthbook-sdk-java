package growthbook.sdk.java.cache.jdbc;

import growthbook.sdk.java.exception.FeatureCacheException;
import growthbook.sdk.java.sandbox.GbCacheManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;

/**
 * JDBC / relational-database implementation of {@link GbCacheManager}.
 *
 * <p>Persists each cached payload as one row in a single narrow table, keyed by the SDK cache key,
 * alongside the write timestamp. Suitable when an application already has a relational database and
 * wants a durable, cross-instance bootstrap/fallback for feature payloads without adding Redis. It
 * is not a high-throughput cache — the SDK stores a single payload per endpoint and reads it on cold
 * start and during background refresh.
 *
 * <p>Depends only on the JDK ({@code java.sql}); the consumer supplies the {@link DataSource} (and
 * driver) and owns connection pooling. When auto-create is disabled, provision the table as:
 * <pre>
 * CREATE TABLE gb_cache (
 *   cache_key  VARCHAR(255) PRIMARY KEY,
 *   content    &lt;CLOB|TEXT|LONGTEXT&gt;,
 *   updated_at BIGINT NOT NULL
 * );
 * </pre>
 *
 * <p>The table must be used by this adapter only: {@link #clearCache()} deletes every row in it.
 *
 * <p>Thread-safe: every operation borrows and returns its own pooled connection.
 */
public final class JdbcGbCacheManager implements GbCacheManager {

    private static final String SELECT_CONTENT    = "SELECT content FROM %s WHERE cache_key = ?";
    private static final String SELECT_UPDATED_AT = "SELECT updated_at FROM %s WHERE cache_key = ?";
    private static final String UPSERT_UPDATE     = "UPDATE %s SET content = ?, updated_at = ? WHERE cache_key = ?";
    private static final String UPSERT_INSERT     = "INSERT INTO %s (cache_key, content, updated_at) VALUES (?, ?, ?)";
    private static final String DELETE_ALL        = "DELETE FROM %s";
    private static final String CREATE_TABLE      =
            "CREATE TABLE IF NOT EXISTS %s (cache_key VARCHAR(255) PRIMARY KEY, content %s, updated_at BIGINT NOT NULL)";

    private final DataSource dataSource;
    private final Clock clock;
    private final String selectContentSql;
    private final String selectUpdatedAtSql;
    private final String updateSql;
    private final String insertSql;
    private final String deleteSql;

    private JdbcGbCacheManager(JdbcCacheOptions options) {
        this.dataSource = options.getDataSource();
        this.clock = options.getClock();
        String table = options.getTableName();
        this.selectContentSql = String.format(SELECT_CONTENT, table);
        this.selectUpdatedAtSql = String.format(SELECT_UPDATED_AT, table);
        this.updateSql = String.format(UPSERT_UPDATE, table);
        this.insertSql = String.format(UPSERT_INSERT, table);
        this.deleteSql = String.format(DELETE_ALL, table);
        if (options.isAutoCreateTable()) {
            createTable(table, options.getDialect());
        }
    }

    public static JdbcGbCacheManager create(DataSource dataSource) {
        return create(JdbcCacheOptions.builder(dataSource).build());
    }

    public static JdbcGbCacheManager create(JdbcCacheOptions options) {
        return new JdbcGbCacheManager(options);
    }

    public static JdbcCacheOptions.Builder builder(DataSource dataSource) {
        return JdbcCacheOptions.builder(dataSource);
    }

    @Override
    public void saveContent(String key, String data) {
        inTransaction("Failed to save GrowthBook feature cache entry for key: " + key,
                connection -> upsert(connection, key, data));
    }

    /**
     * Portable, concurrency-tolerant upsert: try {@code UPDATE}; if it matched nothing, {@code
     * INSERT}; if a concurrent writer won the insert race (duplicate key), roll back and fall back
     * to {@code UPDATE}. The rollback is required on engines such as PostgreSQL, which reject every
     * statement in a transaction after one has failed. Avoids engine-specific {@code MERGE}/{@code
     * ON CONFLICT} syntax.
     */
    private void upsert(Connection connection, String key, String data) throws SQLException {
        long now = clock.millis();
        if (update(connection, key, data, now) > 0) {
            return;
        }
        try (PreparedStatement insert = connection.prepareStatement(insertSql)) {
            insert.setString(1, key);
            insert.setString(2, data);
            insert.setLong(3, now);
            insert.executeUpdate();
        } catch (SQLException insertRace) {
            connection.rollback();
            if (update(connection, key, data, now) == 0) {
                throw insertRace;
            }
        }
    }

    private int update(Connection connection, String key, String data, long now) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(updateSql)) {
            update.setString(1, data);
            update.setLong(2, now);
            update.setString(3, key);
            return update.executeUpdate();
        }
    }

    @Override
    public String loadCache(String key) {
        return selectByKey(selectContentSql, key,
                rs -> rs.getString(1),
                "Failed to read GrowthBook feature cache entry for key: " + key);
    }

    @Override
    public Long getLastUpdatedMillis(String key) {
        return selectByKey(selectUpdatedAtSql, key,
                rs -> {
                    long value = rs.getLong(1);
                    return rs.wasNull() ? null : value;
                },
                "Failed to read GrowthBook feature cache timestamp for key: " + key);
    }

    @Override
    public void clearCache() {
        inTransaction("Failed to clear GrowthBook feature cache", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(deleteSql)) {
                statement.executeUpdate();
            }
        });
    }

    private void createTable(String table, JdbcDialect dialect) {
        String ddl = String.format(CREATE_TABLE, table, dialect.contentColumnType());
        inTransaction("Failed to create GrowthBook feature cache table: " + table, connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(ddl);
            }
        });
    }

    /**
     * Runs a single-column-by-key query, returning the mapped first row or {@code null} when the key
     * is absent. Wraps any {@link SQLException} as a {@link FeatureCacheException} with {@code
     * errorMessage}.
     */
    private <T> T selectByKey(String sql, String key, RowMapper<T> mapper, String errorMessage) {
        return withConnection(errorMessage, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, key);
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? mapper.map(rs) : null;
                }
            }
        });
    }

    /**
     * Runs {@code action} in a transaction that is committed before the connection is returned, or
     * rolled back if it fails. The explicit commit matters for pools that hand out connections with
     * auto-commit disabled and discard uncommitted work on return. The connection's auto-commit mode
     * is restored afterwards.
     */
    private void inTransaction(String errorMessage, TransactionCallback action) {
        withConnection(errorMessage, connection -> {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                action.run(connection);
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
            return null;
        });
    }

    /**
     * Borrows a pooled connection, runs {@code action}, and guarantees the connection is returned.
     * Any {@link SQLException} is wrapped as a {@link FeatureCacheException} with {@code errorMessage}.
     */
    private <T> T withConnection(String errorMessage, ConnectionCallback<T> action) {
        try (Connection connection = dataSource.getConnection()) {
            return action.run(connection);
        } catch (SQLException e) {
            throw new FeatureCacheException(errorMessage, e);
        }
    }

    @FunctionalInterface
    private interface ConnectionCallback<T> {
        T run(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    private interface TransactionCallback {
        void run(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }
}
