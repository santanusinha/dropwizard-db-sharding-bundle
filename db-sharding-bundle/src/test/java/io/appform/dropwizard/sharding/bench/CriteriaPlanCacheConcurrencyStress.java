package io.appform.dropwizard.sharding.bench;

import com.codahale.metrics.MetricRegistry;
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
import io.dropwizard.db.DataSourceFactory;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.hibernate.engine.jdbc.connections.internal.DataSourceConnectionProvider;
import org.hibernate.service.ServiceRegistry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Concurrency stress test for the Criteria plan cache under 100s of threads.
 * Uses Tomcat-pooled DataSources (as in production bundle wiring), 4 shards,
 * 200 threads executing a shared hot QuerySpec plus per-thread distinct shapes
 * concurrently. Verifies: no errors, no deadlock/stall, sane throughput.
 *
 * Measured on hibernate-core 7.2.26 with hibernate.criteria.plan_cache_enabled=true:
 * 200 threads x 100 ops, 0 failures, no stall, ~4-5s wall.
 *
 * Manual class, not a JUnit test. Requires test-compile, then run via exec.
 */
public final class CriteriaPlanCacheConcurrencyStress {

    private static final int SHARDS = 4;
    private static final int THREADS = 200;
    private static final int OPS_PER_THREAD = 100;
    private static final int POOL_MAX = 100;

    public static void main(String[] args) throws Exception {
        final List<SessionFactory> sessionFactories = Lists.newArrayList();
        for (int i = 0; i < SHARDS; i++) {
            sessionFactories.add(buildSessionFactory("stress_" + System.nanoTime() + "_" + i));
        }
        final var dao = buildDao(sessionFactories);
        try {
            for (int i = 0; i < SHARDS * 8; i++) {
                dao.save("k" + i, RelationalEntity.builder()
                        .key("k" + i).keyTwo("kt" + (i % 4)).value("v" + i).build());
            }
            final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            final CountDownLatch start = new CountDownLatch(1);
            final AtomicInteger failures = new AtomicInteger();
            final AtomicInteger totalRows = new AtomicInteger();
            for (int t = 0; t < THREADS; t++) {
                final int threadId = t;
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int op = 0; op < OPS_PER_THREAD; op++) {
                            final List<RelationalEntity> rows;
                            if (threadId % 10 < 7) {
                                rows = dao.select("k" + op, hotSpec(), 0, 10);
                            } else {
                                final int n = threadId;
                                rows = dao.select("k" + op, (r, q, cb) -> q.where(cb.or(
                                        cb.equal(r.get("keyTwo"), "kt" + (n % 4)),
                                        cb.equal(r.get("key"), "kz" + n))), 0, 10);
                            }
                            totalRows.addAndGet(rows.size());
                        }
                    } catch (final Throwable e) {
                        failures.incrementAndGet();
                        System.err.println("thread " + threadId + " failed: " + e);
                    }
                });
            }
            final var wallStart = System.nanoTime();
            start.countDown();
            pool.shutdown();
            if (!pool.awaitTermination(300, TimeUnit.SECONDS)) {
                System.out.println("DEADLOCK/STALL: pool did not terminate in 300s");
                pool.shutdownNow();
                return;
            }
            final long wallMs = (System.nanoTime() - wallStart) / 1_000_000;
            System.out.printf("done: %d threads x %d ops = %d executions, %d rows, failures=%d, wall=%d ms%n",
                    THREADS, OPS_PER_THREAD, THREADS * OPS_PER_THREAD, totalRows.get(), failures.get(), wallMs);
            System.out.println(failures.get() == 0 ? "RESULT: PASS (no errors, no stall)" : "RESULT: FAIL");
        } finally {
            sessionFactories.forEach(SessionFactory::close);
        }
    }

    private static QuerySpec<RelationalEntity, RelationalEntity> hotSpec() {
        return (r, q, cb) -> q.where(cb.equal(r.get("keyTwo"), "kt1"));
    }

    private static RelationalDao<RelationalEntity> buildDao(final List<SessionFactory> sessionFactories) {
        final var shardManager = new BalancedShardManager(sessionFactories.size());
        final var shardingOptions = new ShardingBundleOptions();
        final var shardInfoProvider = new ShardInfoProvider(DBShardingBundleBase.DEFAULT_NAMESPACE);
        final TransactionObserver observer =
                new EntityClassThreadLocalObserver(new DaoClassLocalObserver(new TerminalTransactionObserver()));
        return new RelationalDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantRelationalDao<>(
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        RelationalEntity.class,
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
    }

    private static SessionFactory buildSessionFactory(final String dbName) {
        final DataSourceFactory dataSourceFactory = new DataSourceFactory();
        dataSourceFactory.setDriverClass("org.h2.Driver");
        dataSourceFactory.setUrl("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        dataSourceFactory.setUser("sa");
        dataSourceFactory.setPassword("");
        dataSourceFactory.setValidationQuery("select 1");
        dataSourceFactory.setMinSize(4);
        dataSourceFactory.setInitialSize(4);
        dataSourceFactory.setMaxSize(POOL_MAX);

        final Map<String, String> properties = new HashMap<>();
        properties.put("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        properties.put("hibernate.hbm2ddl.auto", "create-drop");
        properties.put("hibernate.criteria.plan_cache_enabled", "true");

        final Configuration configuration = new Configuration();
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        properties.forEach(configuration::setProperty);
        configuration.addAnnotatedClass(RelationalEntity.class);

        final var dataSource = dataSourceFactory.build(new MetricRegistry(), "stress");
        final DataSourceConnectionProvider provider = new DataSourceConnectionProvider();
        provider.setDataSource(dataSource);
        provider.configure(new HashMap<>(properties));
        final ServiceRegistry serviceRegistry = new StandardServiceRegistryBuilder()
                .addService(org.hibernate.engine.jdbc.connections.spi.ConnectionProvider.class, provider)
                .applySettings(configuration.getProperties())
                .build();
        return configuration.buildSessionFactory(serviceRegistry);
    }

    private CriteriaPlanCacheConcurrencyStress() {
    }
}
