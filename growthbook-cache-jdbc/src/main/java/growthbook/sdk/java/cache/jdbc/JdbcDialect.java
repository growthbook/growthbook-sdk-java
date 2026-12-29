package growthbook.sdk.java.cache.jdbc;

/**
 * Per-database differences for the optional {@code CREATE TABLE} run when
 * {@link JdbcCacheOptions.Builder#autoCreateTable(boolean)} is enabled.
 *
 * <p>All read/write SQL used by {@link JdbcGbCacheManager} is portable ANSI; only the large-text
 * column type of the {@code content} column varies between engines. Databases whose DDL is not
 * covered here (e.g. Oracle, SQL Server) should disable auto-create and provision the table
 * manually — see {@link JdbcGbCacheManager} for the expected schema.
 */
public enum JdbcDialect {
    /** Portable default; uses {@code CLOB}. Works with H2 and other CLOB-supporting engines. */
    GENERIC("CLOB"),
    /** PostgreSQL; uses {@code TEXT}. */
    POSTGRESQL("TEXT"),
    /** MySQL / MariaDB; uses {@code LONGTEXT}. */
    MYSQL("LONGTEXT");

    private final String contentColumnType;

    JdbcDialect(String contentColumnType) {
        this.contentColumnType = contentColumnType;
    }

    String contentColumnType() {
        return contentColumnType;
    }
}
