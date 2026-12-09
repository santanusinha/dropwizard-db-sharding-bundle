package io.appform.dropwizard.sharding.bench;

import com.google.common.collect.Lists;
import io.appform.dropwizard.sharding.DBShardingBundleBase;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.appform.dropwizard.sharding.dao.MultiTenantLookupDao;
import io.appform.dropwizard.sharding.dao.MultiTenantRelationalDao;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.dao.interceptors.DaoClassLocalObserver;
import io.appform.dropwizard.sharding.dao.interceptors.EntityClassThreadLocalObserver;
import io.appform.dropwizard.sharding.dao.testdata.entities.RelationalEntity;
import io.appform.dropwizard.sharding.dao.testdata.entities.TestEntity;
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
 * Whole-DAO path benchmark: lookup get, lookup update, and relational QuerySpec select,
 * for comparing Hibernate 6.6 vs 7.2 on identical DAO code.
 *
 * Measured (H2, 8 shards, 2000 iterations, median of 3 runs each):
 *   H6.6.53 : lookup get ~95 us, lookup update ~66 us, relational select ~36 us
 *   H7.2.26 : lookup get ~45 us, lookup update ~67 us, relational select ~23 us
 *
 * Manual class, not a JUnit test. Requires test-compile, then run via exec.
 */
public final class DaoPathBenchmark {

    private static final int SHARDS = 8;
    private static final int WARMUP = 300;
    private static final int ITERATIONS = 2000;
    private static final int ENTITIES = 64;

    public static void main(String[] args) throws Exception {
        final List<SessionFactory> sessionFactories = Lists.newArrayList();
        for (int i = 0; i < SHARDS; i++) {
            sessionFactories.add(buildSessionFactory("daopath_" + System.nanoTime() + "_" + i));
        }
        final var shardManager = new BalancedShardManager(sessionFactories.size());
        final var shardingOptions = new ShardingBundleOptions();
        final var shardInfoProvider = new ShardInfoProvider(DBShardingBundleBase.DEFAULT_NAMESPACE);
        final TransactionObserver observer =
                new EntityClassThreadLocalObserver(new DaoClassLocalObserver(new TerminalTransactionObserver()));
        final RelationalDao<RelationalEntity> relationalDao = new RelationalDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantRelationalDao<>(
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        RelationalEntity.class,
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        final var lookupDao = new MultiTenantLookupDao<>(
                Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                TestEntity.class,
                Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                observer);
        try {
            for (int i = 0; i < ENTITIES; i++) {
                final String key = "E" + i;
                lookupDao.save(DBShardingBundleBase.DEFAULT_NAMESPACE, TestEntity.builder()
                        .externalId(key).text("n" + i).build());
                relationalDao.save(key, RelationalEntity.builder()
                        .key("r" + i).keyTwo("kt" + (i % 4)).value("v").build());
            }
            for (int i = 0; i < WARMUP; i++) {
                final var key = "E" + (i % ENTITIES);
                final var idx = i;
                lookupDao.get(DBShardingBundleBase.DEFAULT_NAMESPACE, key);
                lookupDao.update(DBShardingBundleBase.DEFAULT_NAMESPACE, key,
                        e -> e.orElseThrow().setText("u" + idx));
                relationalDao.select(key, (r, q, cb) -> q.where(cb.equal(r.get("keyTwo"), "kt1")), 0, 10);
            }
            benchmark("lookup get      ", i -> lookupDao.get(DBShardingBundleBase.DEFAULT_NAMESPACE, "E" + (i % ENTITIES)));
            benchmark("lookup update    ", i -> lookupDao.update(DBShardingBundleBase.DEFAULT_NAMESPACE,
                    "E" + (i % ENTITIES), e -> e.orElseThrow().setText("u" + i)));
            benchmark("relational select", i -> relationalDao.select("E" + (i % ENTITIES),
                    (QuerySpec<RelationalEntity, RelationalEntity>) (r, q, cb) ->
                            q.where(cb.equal(r.get("keyTwo"), "kt1")), 0, 10));
        } finally {
            sessionFactories.forEach(SessionFactory::close);
        }
    }

    private interface DaoOp {
        void run(int i) throws Exception;
    }

    private static void benchmark(final String label, final DaoOp op) throws Exception {
        for (int i = 0; i < 50; i++) {
            op.run(i); // re-warm
        }
        final var start = System.nanoTime();
        for (int i = 0; i < ITERATIONS; i++) {
            op.run(i);
        }
        System.out.printf("%s : %8.1f us/op%n", label, (System.nanoTime() - start) / 1000.0 / ITERATIONS);
    }

    private static SessionFactory buildSessionFactory(final String dbName) {
        final Configuration configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver");
        configuration.setProperty("hibernate.connection.url", "jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1");
        configuration.setProperty("hibernate.hbm2ddl.auto", "create-drop");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.addAnnotatedClass(RelationalEntity.class);
        configuration.addAnnotatedClass(TestEntity.class);
        final ServiceRegistry serviceRegistry = new StandardServiceRegistryBuilder()
                .applySettings(configuration.getProperties()).build();
        return configuration.buildSessionFactory(serviceRegistry);
    }

    private DaoPathBenchmark() {
    }
}
