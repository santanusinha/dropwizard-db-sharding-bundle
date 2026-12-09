package io.appform.dropwizard.sharding.testsupport;

import lombok.experimental.UtilityClass;

/**
 * Resolves the test database connection from system properties so the same suite can run
 * against H2 (default), MySQL or MariaDB:
 * <pre>
 *   -Dtest.db.url=jdbc:mysql://localhost:13306/test
 *   -Dtest.db.driver=com.mysql.cj.jdbc.Driver
 *   -Dtest.db.dialect=org.hibernate.dialect.MySQLDialect
 *   -Dtest.db.user=root  -Dtest.db.password=rootpw
 * </pre>
 * {@code test.db.url} may contain the {@code {db}} placeholder which is replaced with the
 * per-test database name (H2 in-memory databases use distinct names per test).
 */
@UtilityClass
public class TestDatabaseConfig {

    public boolean isH2() {
        return driverClass().contains("h2");
    }

    /**
     * Extra Hibernate configuration properties for tests, from the comma-separated
     * system property {@code test.hibernate.properties} (key=value pairs). Lets
     * benchmark runs toggle settings such as
     * {@code hibernate.criteria.plan_cache_enabled} without code changes.
     */
    public java.util.Map<String, String> hibernateProperties() {
        final var raw = System.getProperty("test.hibernate.properties", "");
        final var properties = new java.util.HashMap<String, String>();
        for (final var pair : raw.split(",")) {
            final var trimmed = pair.trim();
            if (!trimmed.isEmpty()) {
                final var idx = trimmed.indexOf('=');
                if (idx > 0) {
                    properties.put(trimmed.substring(0, idx), trimmed.substring(idx + 1));
                }
            }
        }
        return properties;
    }

    public String dialect() {
        return System.getProperty("test.db.dialect", "org.hibernate.dialect.H2Dialect");
    }

    public String driverClass() {
        return System.getProperty("test.db.driver", "org.h2.Driver");
    }

    public String url(String dbName) {
        final String url = System.getProperty("test.db.url", "jdbc:h2:mem:" + dbName);
        return url.replace("{db}", dbName);
    }

    public String user() {
        return System.getProperty("test.db.user", null);
    }

    public String password() {
        return System.getProperty("test.db.password", null);
    }

    /**
     * Applies small connection-pool sizes to a Dropwizard {@link io.dropwizard.db.DataSourceFactory}
     * for non-H2 test databases. Tests that build hundreds of shard session factories
     * (e.g. 1024 in ShardOrderValidationTest) would otherwise exhaust the database
     * server's connection/thread limits with default pool sizes.
     */
    public void applyPoolLimits(final io.dropwizard.db.DataSourceFactory dataSourceFactory) {
        if (!isH2()) {
            dataSourceFactory.setMinSize(1);
            dataSourceFactory.setInitialSize(1);
            dataSourceFactory.setMaxSize(2);
        }
    }

    /**
     * Applies credentials to a Dropwizard {@link io.dropwizard.db.DataSourceFactory} when
     * non-default test database credentials are configured (ignored for H2).
     */
    public void applyCredentials(final io.dropwizard.db.DataSourceFactory dataSourceFactory) {
        final var configuredUser = user();
        if (null != configuredUser) {
            dataSourceFactory.setUser(configuredUser);
            dataSourceFactory.setPassword(password());
        }
        hibernateProperties().forEach((k, v) -> dataSourceFactory.getProperties().put(k, v));
    }

    /**
     * Puts credential Hibernate connection properties on the given configuration when
     * non-default test database credentials are configured (ignored for H2).
     */
    public void applyCredentials(final org.hibernate.cfg.Configuration configuration) {
        final var configuredUser = user();
        if (null != configuredUser) {
            configuration.setProperty("hibernate.connection.username", configuredUser);
            configuration.setProperty("hibernate.connection.password", password());
        }
        configuration.setProperties(merge(hibernateProperties(), configuration));
    }

    private static java.util.Properties merge(final java.util.Map<String, String> overrides,
                                              final org.hibernate.cfg.Configuration configuration) {
        final var merged = new java.util.Properties();
        configuration.getProperties().forEach((k, v) -> merged.put(k, v));
        overrides.forEach((k, v) -> merged.put(k, v));
        return merged;
    }
}
