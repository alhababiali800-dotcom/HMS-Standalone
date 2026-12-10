package hms.postgres;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/** Holds the server's PostgreSQL pool for the lifetime of a running process. */
public final class PostgresPool implements AutoCloseable {
    private final HikariDataSource pool;
    private final ClinicDatabase database;
    private final AuthenticationRepository authentication;

    public PostgresPool(String jdbcUrl, String username, String password, String schema, int maxConnections) {
        if (schema == null || !schema.matches("[a-z][a-z0-9_]{0,62}"))
            throw new IllegalArgumentException("Invalid PostgreSQL schema name.");
        var settings = new HikariConfig();
        settings.setJdbcUrl(jdbcUrl);
        settings.setUsername(username);
        settings.setPassword(password);
        settings.setSchema(schema);
        settings.setMaximumPoolSize(maxConnections);
        settings.setMinimumIdle(0);
        settings.setConnectionTimeout(5_000);
        settings.setValidationTimeout(2_000);
        this.pool = new HikariDataSource(settings);
        this.database = new ClinicDatabase(pool);
        this.authentication = new AuthenticationRepository(pool);
    }

    public ClinicDatabase database() {
        return database;
    }

    public AuthenticationRepository authentication() {
        return authentication;
    }

    @Override
    public void close() {
        pool.close();
    }
}
