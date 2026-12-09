/*
 * Copyright 2026 Santanu Sinha <santanu.sinha@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package io.appform.dropwizard.sharding.dao;

import io.appform.dropwizard.sharding.DBShardingBundleBase;
import io.appform.dropwizard.sharding.ShardInfoProvider;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.appform.dropwizard.sharding.dao.testdata.entities.TestEntity;
import io.appform.dropwizard.sharding.observers.internal.ListenerTriggeringObserver;
import io.appform.dropwizard.sharding.query.QuerySpec;
import io.appform.dropwizard.sharding.query.QueryUtils;
import io.appform.dropwizard.sharding.sharding.BalancedShardManager;
import io.appform.dropwizard.sharding.sharding.ShardManager;
import lombok.val;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import com.google.common.collect.Lists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies query plan cache behavior for DAO criteria queries (issue #206).
 *
 * <p>Hibernate 6.6 keys criteria query plan cache entries by {@code SqmStatement} object
 * identity, so freshly built criteria queries can never produce a cache hit. The DAO marks
 * such queries as not plan-cacheable so they do not churn the bounded plan cache with dead
 * entries that evict useful HQL/named-query plans. Structural criteria plan caching is
 * available from Hibernate ORM 7.2 onwards.</p>
 */
public class QueryPlanCacheTest {

    private List<SessionFactory> sessionFactories = Lists.newArrayList();
    private LookupDao<TestEntity> lookupDao;

    private SessionFactory buildSessionFactory(String dbName) {
        Configuration configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver");
        configuration.setProperty("hibernate.connection.url", "jdbc:h2:mem:" + dbName);
        configuration.setProperty("hibernate.hbm2ddl.auto", "create");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.setProperty("hibernate.generate_statistics", "true");
        configuration.addAnnotatedClass(TestEntity.class);

        StandardServiceRegistry serviceRegistry
                = new StandardServiceRegistryBuilder().applySettings(
                        configuration.getProperties())
                .build();
        return configuration.buildSessionFactory(serviceRegistry);
    }

    @BeforeEach
    public void before() {
        for (int i = 0; i < 1; i++) {
            sessionFactories.add(buildSessionFactory(String.format("qpctest_db_%d", i)));
        }
        final ShardManager shardManager = new BalancedShardManager(sessionFactories.size());
        final ShardingBundleOptions shardingOptions = new ShardingBundleOptions();
        final ShardInfoProvider shardInfoProvider = new ShardInfoProvider("default");
        val observer = new ListenerTriggeringObserver();
        lookupDao = new LookupDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantLookupDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        TestEntity.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
    }

    @AfterEach
    public void after() {
        sessionFactories.forEach(SessionFactory::close);
    }

    private long totalPlanCacheMissCount() {
        return sessionFactories.stream()
                .mapToLong(sf -> sf.getStatistics().getQueryPlanCacheMissCount())
                .sum();
    }

    @Test
    public void repeatedLookupsShouldNotChurnPlanCache() throws Exception {
        TestEntity entity = TestEntity.builder()
                .externalId("planKey")
                .text("Some Text")
                .build();
        lookupDao.save(entity);

        Optional<TestEntity> first = lookupDao.get("planKey");
        assertTrue(first.isPresent());

        long missesAfterFirst = totalPlanCacheMissCount();

        for (int i = 0; i < 10; i++) {
            Optional<TestEntity> result = lookupDao.get("planKey");
            assertTrue(result.isPresent());
        }

        long missesAfterAll = totalPlanCacheMissCount();
        // Criteria queries are not plan-cacheable: no new plans inserted, so misses must stay flat
        assertEquals(missesAfterFirst, missesAfterAll,
                "Lookups must not insert entries into the query plan cache. Before: "
                        + missesAfterFirst + ", after: " + missesAfterAll);
    }

    @Test
    public void querySpecLookupsShouldNotChurnPlanCache() throws Exception {
        TestEntity entity = TestEntity.builder()
                .externalId("specKey")
                .text("Some Text")
                .build();
        lookupDao.save(entity);

        QuerySpec<TestEntity, TestEntity> spec = (queryRoot, query, criteriaBuilder) ->
                query.where(QueryUtils.equalityFilter(
                        criteriaBuilder, queryRoot, "externalId", "specKey"));

        Optional<TestEntity> first = lookupDao.get("specKey", (UnaryOperator<QuerySpec<TestEntity, TestEntity>>) x -> spec);
        assertTrue(first.isPresent());

        long missesAfterFirst = totalPlanCacheMissCount();

        for (int i = 0; i < 10; i++) {
            Optional<TestEntity> result = lookupDao.get("specKey", (UnaryOperator<QuerySpec<TestEntity, TestEntity>>) x -> spec);
            assertTrue(result.isPresent());
        }

        long missesAfterAll = totalPlanCacheMissCount();
        // Dynamic spec queries are not plan-cacheable: no new plans inserted, so misses must stay flat
        assertEquals(missesAfterFirst, missesAfterAll,
                "Dynamic QuerySpec lookups must not insert entries into the query plan cache. Before: "
                        + missesAfterFirst + ", after: " + missesAfterAll);
    }
}
