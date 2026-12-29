package growthbook.sdk.java.cache.jdbc;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable configuration for {@link JdbcGbCacheManager}.
 *
 * <p>Obtain an instance via {@link #builder(DataSource)}. The {@link DataSource} is supplied by the
 * consumer (the SDK never opens raw connections or manages a pool); the remaining settings default
 * to a portable, auto-created {@code gb_cache} table.
 */
public final class JdbcCacheOptions {

    /** Table/identifier safety guard — auto-create/read/write SQL interpolate the table name. */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final DataSource dataSource;
    private final String tableName;
    private final JdbcDialect dialect;
    private final boolean autoCreateTable;
    private final Clock clock;

    private JdbcCacheOptions(Builder builder) {
        this.dataSource = builder.dataSource;
        this.tableName = builder.tableName;
        this.dialect = builder.dialect;
        this.autoCreateTable = builder.autoCreateTable;
        this.clock = builder.clock;
    }

    public static Builder builder(DataSource dataSource) {
        return new Builder(dataSource);
    }

    public DataSource getDataSource() {
        return dataSource;
    }

    public String getTableName() {
        return tableName;
    }

    public JdbcDialect getDialect() {
        return dialect;
    }

    public boolean isAutoCreateTable() {
        return autoCreateTable;
    }

    public Clock getClock() {
        return clock;
    }

    public static final class Builder {
        private final DataSource dataSource;
        private String tableName = "gb_cache";
        private JdbcDialect dialect = JdbcDialect.GENERIC;
        private boolean autoCreateTable = true;
        private Clock clock = Clock.systemUTC();

        private Builder(DataSource dataSource) {
            this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        }

        /**
         * Table the adapter reads and writes. Must be a plain SQL identifier
         * ({@code [A-Za-z_][A-Za-z0-9_]*}); it is validated because it is interpolated into SQL
         * rather than bound as a parameter.
         */
        public Builder tableName(String tableName) {
            Objects.requireNonNull(tableName, "tableName must not be null");
            if (!SAFE_IDENTIFIER.matcher(tableName).matches()) {
                throw new IllegalArgumentException("tableName must be a plain SQL identifier: " + tableName);
            }
            this.tableName = tableName;
            return this;
        }

        public Builder dialect(JdbcDialect dialect) {
            this.dialect = Objects.requireNonNull(dialect, "dialect must not be null");
            return this;
        }

        /**
         * When {@code true} (default) the adapter issues {@code CREATE TABLE IF NOT EXISTS} on first
         * use. Disable it for engines whose DDL is not covered by {@link JdbcDialect} (Oracle, SQL
         * Server) or when the table is managed by migrations.
         */
        public Builder autoCreateTable(boolean autoCreateTable) {
            this.autoCreateTable = autoCreateTable;
            return this;
        }

        /** Clock used to stamp {@code updated_at}; injectable so tests are deterministic. */
        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock must not be null");
            return this;
        }

        public JdbcCacheOptions build() {
            return new JdbcCacheOptions(this);
        }

        public JdbcGbCacheManager buildManager() {
            return JdbcGbCacheManager.create(build());
        }
    }
}
