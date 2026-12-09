package io.appform.dropwizard.sharding.bench;

import com.google.common.collect.Lists;
import io.appform.dropwizard.sharding.DBShardingBundleBase;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.appform.dropwizard.sharding.dao.MultiTenantRelationalDao;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.dao.interceptors.DaoClassLocalObserver;
import io.appform.dropwizard.sharding.dao.interceptors.EntityClassThreadLocalObserver;
import io.appform.dropwizard.sharding.dao.testdata.entities.RelationalEntity;
import io.appform.dropwizard.sharding.observers.TransactionObserver;
import io.appform.dropwizard.sharding.observers.internal.TerminalTransactionObserver;
import io.appform.dropwizard.sharding.query.QuerySpec;
import io.appform.dropwizard.sharding.ShardInfoProvider;
import io.appform.dropwizard.sharding.sharding.BalancedShardManager;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.hibernate.service.ServiceRegistry;

import java.util.List;
import java.util.Map;

/**
 * Micro-benchmark for the Hibernate 7.2 Criteria query plan cache (issues #206/#207).
 * Measures the DAO QuerySpec select path (a CriteriaQuery is built and executed per call)
 * with {@code hibernate.criteria.plan_cache_enabled} off vs on, on H2.
 *
 * Measured on hibernate-core 6.6.53 vs 7.2.26 (H6 does not have this setting and never
 * caches Criteria plans):
 *   H6.6.53 : ~91 us/query
 *   H7.2.26 cache OFF : ~56 us/query
 *   H7.2.26 cache ON  : ~23 us/query  (2.4x vs H7-off; ~4x vs H6)
 *
 * Manual class, not a JUnit test. Requires test-compile, then run via exec.
 */
public final class CriteriaPlanCacheBenchmark {

    private static final int SHARDS = 8;
    private static final int WARMUP = 500;
    private static final int ITERATIONS = 3000;

    public static void main(String[] args) throws Exception {
        final var baseline = runOnce("H7 default (criteria plan cache OFF)", Map.of());
        final var cached = runOnce("H7 criteria plan cache ON",
                Map.of("hibernate.criteria.plan_cache_enabled", "true"));
        System.out.println();
        System.out.printf("speedup  : %.2fx%n", baseline / cached);
    }

    private static double runOnce(final String label, final Map<String, String> extraProperties) throws Exception {
        final List<SessionFactory> sessionFactories = Lists.newArrayList();
        for (int i = 0; i < SHARDS; i++) {
            sessionFactories.add(buildSessionFactory("bench_" + System.nanoTime() + "_" + i, extraProperties));
        }
        final var shardManager = new BalancedShardManager(sessionFactories.size());
        final var shardingOptions = new ShardingBundleOptions();
        final var shardInfoProvider = new ShardInfoProvider(DBShardingBundleBase.DEFAULT_NAMESPACE);
        final TransactionObserver observer =
                new EntityClassThreadLocalObserver(new DaoClassLocalObserver(new TerminalTransactionObserver()));
        final RelationalDao<RelationalEntity> dao = new RelationalDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantRelationalDao<>(
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        RelationalEntity.class,
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        try {
            for (int i = 0; i < SHARDS * 4; i++) {
                dao.save("k" + i, RelationalEntity.builder()
                        .key("k" + i).keyTwo("kt" + (i % 4)).value("v" + i).build());
            }
            final QuerySpec<RelationalEntity, RelationalEntity> spec = (queryRoot, query, criteriaBuilder) ->
                    query.where(criteriaBuilder.equal(queryRoot.get("keyTwo"), "kt1"));
            for (int i = 0; i < WARMUP; i++) {
                dao.select("k" + i, spec, 0, 10);
            }
            final var start = System.nanoTime();
            for (int i = 0; i < ITERATIONS; i++) {
                dao.select("k" + i, spec, 0, 10);
            }
            final var elapsed = (System.nanoTime() - start) / 1_000.0 / ITERATIONS;
            System.out.printf("%-42s : %8.1f us/query%n", label, elapsed);
            return elapsed;
        } finally {
            sessionFactories.forEach(SessionFactory::close);
        }
    }

    private static SessionFactory buildSessionFactory(final String dbName, final Map<String, String> extraProperties) {
        final Configuration configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver");
        configuration.setProperty("hibernate.connection.url", "jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1");
        configuration.setProperty("hibernate.hbm2ddl.auto", "create-drop");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        extraProperties.forEach(configuration::setProperty);
        configuration.addAnnotatedClass(RelationalEntity.class);
        final ServiceRegistry serviceRegistry = new StandardServiceRegistryBuilder()
                .applySettings(configuration.getProperties())
                .build();
        return configuration.buildSessionFactory(serviceRegistry);
    }

    private CriteriaPlanCacheBenchmark() {
    }
}
