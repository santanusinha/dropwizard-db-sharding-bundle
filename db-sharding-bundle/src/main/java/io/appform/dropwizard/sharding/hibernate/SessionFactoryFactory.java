package io.appform.dropwizard.sharding.hibernate;

import io.appform.dropwizard.sharding.healthcheck.HealthCheckManager;
import io.dropwizard.db.DataSourceFactory;
import io.dropwizard.db.DatabaseConfiguration;
import io.dropwizard.db.ManagedDataSource;
import io.dropwizard.db.PooledDataSourceFactory;
import io.dropwizard.setup.Environment;
import io.dropwizard.util.Duration;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.engine.jdbc.connections.internal.DataSourceConnectionProvider;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.service.ServiceRegistry;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static java.util.Objects.requireNonNull;

@Slf4j
public abstract class SessionFactoryFactory<T> implements DatabaseConfiguration<T> {

    public static final String DEFAULT_NAME = "hibernate";

    private final List<Class<?>> entities;
    private final HealthCheckManager healthCheckManager;

    private SessionFactory sessionFactory;


    protected SessionFactoryFactory(final List<Class<?>> entities,
                                    final HealthCheckManager healthCheckManager) {
        this.entities = entities;
        this.healthCheckManager = healthCheckManager;
    }

    protected String name() {
        return DEFAULT_NAME;
    }

    public SessionFactorySource build(T configuration, Environment environment) throws Exception {
        final PooledDataSourceFactory dbConfig = getDataSourceFactory(configuration);
        disableAutoCommit(dbConfig);
        final ManagedDataSource dataSource = dbConfig.build(environment.metrics(), name());
        final ConnectionProvider provider = buildConnectionProvider(dataSource, dbConfig.getProperties());
        this.sessionFactory = buildSessionFactory(
                dbConfig,
                provider,
                dbConfig.getProperties(),
                entities);
        healthCheckManager.register(name(), new SessionFactoryHealthCheck(
                environment.getHealthCheckExecutorService(),
                dbConfig.getValidationQueryTimeout().orElse(Duration.seconds(5)),
                sessionFactory,
                dbConfig.getValidationQuery()));
        log.info("Initialized db sharding bundle for shard {}", name());
        return SessionFactorySource.builder()
                .dataSource(dataSource)
                .factory(sessionFactory)
                .build();
    }

    private void disableAutoCommit(final PooledDataSourceFactory dbConfig) {
        if (dbConfig instanceof DataSourceFactory) {
            ((DataSourceFactory) dbConfig).setAutoCommitByDefault(false);
        } else {
            throw new IllegalArgumentException(
                    "Unsupported type: " + dbConfig.getClass().getName()
                    + ". Only DataSourceFactory is supported for disabling autoCommit.");
        }
    }

    private ConnectionProvider buildConnectionProvider(final DataSource dataSource,
                                                       final Map<String, String> properties) {
        final DataSourceConnectionProvider connectionProvider = new DataSourceConnectionProvider();
        connectionProvider.setDataSource(dataSource);
        Map<String, Object> newProperties = properties.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        connectionProvider.configure(newProperties);
        return connectionProvider;
    }

    private SessionFactory buildSessionFactory(final PooledDataSourceFactory dbConfig,
                                               final ConnectionProvider connectionProvider,
                                               final Map<String, String> properties,
                                               final List<Class<?>> entities) {

        final BootstrapServiceRegistry bootstrapServiceRegistry = new BootstrapServiceRegistryBuilder().build();
        final Configuration configuration = new Configuration(bootstrapServiceRegistry);
        configuration.setProperty(AvailableSettings.CURRENT_SESSION_CONTEXT_CLASS, "managed");
        configuration.setProperty(AvailableSettings.USE_SQL_COMMENTS, Boolean.toString(dbConfig.isAutoCommentsEnabled()));
        configuration.setProperty(AvailableSettings.USE_GET_GENERATED_KEYS, "true");
        configuration.setProperty(AvailableSettings.GENERATE_STATISTICS, "true");
        configuration.setProperty(AvailableSettings.ORDER_UPDATES, "true");
        configuration.setProperty(AvailableSettings.ORDER_INSERTS, "true");
        // Criteria query plans are NOT cached by Hibernate by default (7.2 introduced this
        // switch, disabled by default). The DAO QuerySpec path builds and interprets a
        // CriteriaQuery on every call; caching the interpretation makes it ~2.4x faster
        // (see CriteriaPlanCacheBenchmark). The cache is a bounded BoundedConcurrentHashMap
        // (hibernate.query.plan_cache_max_size, default 2048) — no unbounded memory growth.
        // Applied before user properties so an explicit user setting still overrides it.
        configuration.setProperty(QuerySettings.CRITERIA_PLAN_CACHE_ENABLED, "true");
        for (Map.Entry<String, String> property : properties.entrySet()) {
            configuration.setProperty(property.getKey(), property.getValue());
        }
        // Must be set after user properties to prevent override — paired with disableAutoCommit() on the pool
        configuration.setProperty(AvailableSettings.CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT, "true");
        addAnnotatedClasses(configuration, entities);
        final ServiceRegistry registry = new StandardServiceRegistryBuilder(bootstrapServiceRegistry)
                .addService(ConnectionProvider.class, connectionProvider)
                .applySettings(configuration.getProperties())
                .build();
        return configuration.buildSessionFactory(registry);
    }

    public SessionFactory getSessionFactory() {
        return requireNonNull(sessionFactory);
    }

    private void addAnnotatedClasses(final Configuration configuration,
                                     final Iterable<Class<?>> entities) {
        final SortedSet<String> entityClasses = new TreeSet<>();
        for (Class<?> klass : entities) {
            configuration.addAnnotatedClass(klass);
            entityClasses.add(klass.getCanonicalName());
        }
        log.info("Entity classes: {}", entityClasses);
    }
}
