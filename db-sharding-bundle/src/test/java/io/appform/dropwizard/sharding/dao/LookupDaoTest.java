/*
 * Copyright 2016 Santanu Sinha <santanu.sinha@gmail.com>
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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import io.appform.dropwizard.sharding.DBShardingBundleBase;
import io.appform.dropwizard.sharding.ShardInfoProvider;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.appform.dropwizard.sharding.dao.interceptors.TimerObserver;
import io.appform.dropwizard.sharding.dao.listeners.LoggingListener;
import io.appform.dropwizard.sharding.dao.testdata.entities.Audit;
import io.appform.dropwizard.sharding.dao.testdata.entities.Phone;
import io.appform.dropwizard.sharding.dao.testdata.entities.TestEntity;
import io.appform.dropwizard.sharding.dao.testdata.entities.TestEntityWithAIId;
import io.appform.dropwizard.sharding.dao.testdata.entities.Transaction;
import io.appform.dropwizard.sharding.observers.internal.ListenerTriggeringObserver;
import io.appform.dropwizard.sharding.query.QuerySpec;
import io.appform.dropwizard.sharding.query.QueryUtils;
import io.appform.dropwizard.sharding.sharding.BalancedShardManager;
import io.appform.dropwizard.sharding.sharding.ShardManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LookupDaoTest {

    private List<SessionFactory> sessionFactories = Lists.newArrayList();
    private LookupDao<TestEntity> lookupDao;
    private LookupDao<TestEntityWithAIId> lookupDaoForAI;
    private LookupDao<Phone> phoneDao;
    private RelationalDao<Transaction> transactionDao;
    private RelationalDao<Audit> auditDao;

    private SessionFactory buildSessionFactory(String dbName) {
        Configuration configuration = new Configuration();
        configuration.setProperty("hibernate.dialect",
                io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.dialect());
        configuration.setProperty("hibernate.connection.driver_class",
                io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.driverClass());
        configuration.setProperty("hibernate.connection.url", io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.url(dbName));
        io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.applyCredentials(configuration);
        configuration.setProperty("hibernate.hbm2ddl.auto", "create");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.setProperty("hibernate.show_sql", "true");
        configuration.setProperty("hibernate.format_sql", "true");
        configuration.addAnnotatedClass(TestEntity.class);
        configuration.addAnnotatedClass(TestEntityWithAIId.class);
        configuration.addAnnotatedClass(Phone.class);
        configuration.addAnnotatedClass(Transaction.class);
        configuration.addAnnotatedClass(Audit.class);

        StandardServiceRegistry serviceRegistry
                = new StandardServiceRegistryBuilder().applySettings(
                        configuration.getProperties())
                .build();
        return configuration.buildSessionFactory(serviceRegistry);
    }

    @BeforeEach
    public void before() {
        for (int i = 0; i < 2; i++) {
            sessionFactories.add(buildSessionFactory(String.format("db_%d", i)));
        }
        final ShardManager shardManager = new BalancedShardManager(sessionFactories.size());
        final ShardingBundleOptions shardingOptions= new ShardingBundleOptions();
        final ShardInfoProvider shardInfoProvider = new ShardInfoProvider("default");
        val observer = new TimerObserver(new ListenerTriggeringObserver().addListener(new LoggingListener()));
        lookupDao = new LookupDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantLookupDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        TestEntity.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        lookupDaoForAI = new LookupDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantLookupDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        TestEntityWithAIId.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        phoneDao = new LookupDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantLookupDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        Phone.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        transactionDao = new RelationalDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantRelationalDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        Transaction.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
        auditDao = new RelationalDao<>(DBShardingBundleBase.DEFAULT_NAMESPACE,
                new MultiTenantRelationalDao<>(Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, sessionFactories),
                        Audit.class, Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardManager),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardingOptions),
                        Map.of(DBShardingBundleBase.DEFAULT_NAMESPACE, shardInfoProvider),
                        observer));
    }

    @AfterEach
    public void after() {
        sessionFactories.forEach(SessionFactory::close);
    }

    @Test
    public void testSave() throws Exception {
        TestEntity testEntity = TestEntity.builder()
                .externalId("testId")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity);

        assertEquals(true, lookupDao.exists("testId"));
        assertEquals(false, lookupDao.exists("testId1"));
        Optional<TestEntity> result = lookupDao.get("testId");
        assertEquals("Some Text",
                result.get()
                        .getText());

        testEntity.setText("Some New Text");
        lookupDao.save(testEntity);
        result = lookupDao.get("testId");
        assertEquals("Some New Text",
                result.get()
                        .getText());

        boolean updateStatus = lookupDao.update("testId", entity -> {
            if (entity.isPresent()) {
                TestEntity e = entity.get();
                e.setText("Updated text");
                return e;
            }
            return null;
        });

        assertTrue(updateStatus);
        result = lookupDao.get("testId");
        assertEquals("Updated text",
                result.get()
                        .getText());

        updateStatus = lookupDao.update("testIdxxx", entity -> {
            if (entity.isPresent()) {
                TestEntity e = entity.get();
                e.setText("Updated text");
                return e;
            }
            return null;
        });

        assertFalse(updateStatus);
    }

    @Test
    public void testCreateOrUpdate() {
        val saved = lookupDaoForAI.createOrUpdate("testId",
                                                  e -> e.setText("Some Other Text"),
                                                  () -> TestEntityWithAIId.builder()
                                                          .externalId("testId")
                                                          .text("Some New Text")
                                                          .build())
                .orElse(null);
        assertNotNull(saved);
        assertEquals("Some New Text", saved.getText());

        val updated = lookupDaoForAI.createOrUpdate("testId",
                                                    e -> e.setText("Some Other Text"),
                                                    () -> TestEntityWithAIId.builder()
                                                            .externalId("testId")
                                                            .text("Some New Text")
                                                            .build())
                .orElse(null);
        assertNotNull(updated);
        assertEquals(saved.getId(), updated.getId());
        assertEquals("Some Other Text", updated.getText());
    }

    @Test
    public void testScatterGather() throws Exception {
        List<TestEntity> results = lookupDao.scatterGather((queryRoot, query, criteriaBuilder) -> {
            query.where(QueryUtils.equalityFilter(criteriaBuilder, queryRoot, "externalId", "testId"));
        });
        assertTrue(results.isEmpty());

        TestEntity testEntity = TestEntity.builder()
                .externalId("testId")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity);
        results = lookupDao.scatterGather((queryRoot, query, criteriaBuilder) -> {
            query.where(QueryUtils.equalityFilter(criteriaBuilder, queryRoot, "externalId", "testId"));
        });
        assertFalse(results.isEmpty());
        assertEquals("Some Text",
                results.get(0)
                        .getText());
    }

    @Test
    public void testScatterGatherWithQuerySpec() throws Exception {
        List<TestEntity> results = lookupDao
                .scatterGather((queryRoot, query, criteriaBuilder) -> {
                    query.where(QueryUtils.equalityFilter(criteriaBuilder, queryRoot, "externalId", "testId"));
                });
        assertTrue(results.isEmpty());
        TestEntity testEntity = TestEntity.builder()
                .externalId("testId")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity);
        results = lookupDao.scatterGather((queryRoot, query, criteriaBuilder) -> {
            query.where(QueryUtils.equalityFilter(criteriaBuilder, queryRoot, "externalId", "testId"));
        });
        assertFalse(results.isEmpty());
        assertEquals("Some Text",
                results.get(0)
                        .getText());
    }

    @Test
    public void testScatterGatherWithQuerySpecWithPagination() throws Exception {
        List<TestEntity> results = lookupDao
                .scatterGather((queryRoot, query, criteriaBuilder)
                        -> query.where(criteriaBuilder.equal(queryRoot.get("externalId"), "testId")), 0, 1);
        assertTrue(results.isEmpty());
        TestEntity testEntity1 = TestEntity.builder()
                .externalId("testId1")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity1);
        TestEntity testEntity2 = TestEntity.builder()
                .externalId("testId2")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity2);
        results = lookupDao
                .scatterGather((queryRoot, query, criteriaBuilder)
                        -> query.where(criteriaBuilder.equal(queryRoot.get("externalId"), "testId")), 0, 2);
        results = lookupDao.scatterGather((queryRoot, query, criteriaBuilder) -> {
            query.where(QueryUtils.equalityFilter(criteriaBuilder, queryRoot, "text", "Some Text"));
        });
        assertFalse(results.isEmpty());
        assertEquals(2, results.size());
        assertEquals("Some Text", results.get(0)
                        .getText());
    }

    @Test
    public void testListGetQuery() throws Exception {
        List<String> lookupKeys = Lists.newArrayList();
        lookupKeys.add("testId1");
        List<TestEntity> results = lookupDao.get(lookupKeys);
        assertTrue(results.isEmpty());

        TestEntity testEntity1 = TestEntity.builder()
                .externalId("testId1")
                .text("Some Text 1")
                .build();
        lookupDao.save(testEntity1);
        results = lookupDao.get(lookupKeys);
        assertFalse(results.isEmpty());
        assertEquals(1, results.size());
        assertEquals("Some Text 1",
                results.get(0)
                        .getText());

        TestEntity testEntity2 = TestEntity.builder()
                .externalId("testId2")
                .text("Some Text 2")
                .build();
        lookupDao.save(testEntity2);
        lookupKeys.add("testId2");
        results = lookupDao.get(lookupKeys);
        assertFalse(results.isEmpty());
        assertEquals(2, results.size());
    }

    @Test
    public void testUpdateUsingNamedQueryRowUpdated() throws Exception {
        val id = UUID.randomUUID().toString();
        val testEntity = TestEntity.builder()
                .externalId(id)
                .text(UUID.randomUUID().toString())
                .build();
        lookupDao.save(testEntity);

        val newText = UUID.randomUUID().toString();
        int rowsUpdated = lookupDao.updateUsingQuery(id, UpdateOperationMeta.builder()
                .queryName("testTextUpdateQuery")
                .params(ImmutableMap.of("externalId", id,
                                        "text", newText))
                .build());
        assertEquals(1, rowsUpdated);

        val persistedEntity = lookupDao.get(id).orElse(null);
        assertNotNull(persistedEntity);
        assertEquals(newText, persistedEntity.getText());
    }

    @Test
    public void testUpdateUsingNamedQueryNoRowUpdated() throws Exception {
        val id = UUID.randomUUID().toString();
        val testEntity = TestEntity.builder()
                .externalId(id)
                .text(UUID.randomUUID().toString())
                .build();
        lookupDao.save(testEntity);

        val newText = UUID.randomUUID().toString();
        int rowsUpdated = lookupDao.updateUsingQuery(id, UpdateOperationMeta.builder()
                .queryName("testTextUpdateQuery")
                .params(ImmutableMap.of("externalId", UUID.randomUUID().toString(),
                                        "text", newText))
                .build());
        assertEquals(0, rowsUpdated);

        val persistedEntity = lookupDao.get(id).orElse(null);
        assertNotNull(persistedEntity);
        assertEquals(testEntity.getText(), persistedEntity.getText());
    }

    @Test
    public void testSaveInParentBucket() throws Exception {
        final String phoneNumber = "9830968020";

        Phone phone = Phone.builder()
                .phone(phoneNumber)
                .build();

        Phone savedPhone = phoneDao.save(phone)
                .get();

        Transaction transaction = Transaction.builder()
                .transactionId("testTxn")
                .to("9830703153")
                .amount(100)
                .phone(savedPhone)
                .build();

        transactionDao.save(savedPhone.getPhone(), transaction)
                .get();
        {
            Transaction resultTx = transactionDao.get(phoneNumber, "testTxn")
                    .get();
            assertEquals(phoneNumber,
                    resultTx.getPhone()
                            .getPhone());
            assertTrue(transactionDao.exists(phoneNumber, "testTxn"));
            assertFalse(transactionDao.exists(phoneNumber, "testTxn1"));
        }
        {
            Optional<Transaction> resultTx = transactionDao.get(phoneNumber, "testTxn1");
            assertFalse(resultTx.isPresent());
        }
        saveAudit(phoneNumber, "testTxn", "Started");
        saveAudit(phoneNumber, "testTxn", "Underway");
        saveAudit(phoneNumber, "testTxn", "Completed");

        assertEquals(3, auditDao.count(phoneNumber, (queryRoot, query, criteriaBuilder) -> {
            query.where(criteriaBuilder.equal(queryRoot.get("transaction").get("transactionId"), "testTxn"));
        }));

        List<Audit> audits = auditDao.select(phoneNumber, (queryRoot, query, criteriaBuilder) -> {
            query.where(criteriaBuilder.equal(queryRoot.get("transaction").get("transactionId"), "testTxn"));
        }, 0, 10);
        assertEquals("Started",
                audits.get(0)
                        .getText());

    }

    private void saveAudit(String phone, String transaction, String text) throws Exception {
        auditDao.save(phone, Audit.builder()
                .text(text)
                .transaction(Transaction.builder()
                        .transactionId(transaction)
                        .build())
                .build());
    }

    @Test
    public void testHierarchy() throws Exception {
        final String phoneNumber = "9986032019";
        saveHierarchy(phoneNumber);
        saveHierarchy("9986402019");

        List<Audit> audits = auditDao.select(phoneNumber, (queryRoot, query, criteriaBuilder) -> {
            query.where(criteriaBuilder.equal(queryRoot.get("transaction").get("transactionId"), "newTxn-" + phoneNumber));
        }, 0, 10);

        assertEquals(2, audits.size());

        List<Audit> allAudits = auditDao.scatterGather((queryRoot, query, criteriaBuilder) -> {
            // No restrictions, select all
        }, 0, 10);
        assertEquals(4, allAudits.size());
    }


    private void saveHierarchy(String phone) throws Exception {

        Transaction transaction = Transaction.builder()
                .transactionId("newTxn-" + phone)
                .amount(100)
                .to("9986402019")
                .build();

        Audit started = Audit.builder()
                .text("Started")
                .transaction(transaction)
                .build();

        Audit completed = Audit.builder()
                .text("Completed")
                .transaction(transaction)
                .build();

        transaction.setAudits(ImmutableList.of(started, completed));

        transactionDao.save(phone, transaction);
    }

    @Test
    public void deleteTest() throws Exception {
        TestEntity testEntity = TestEntity.builder()
                .externalId("testId")
                .text("Some Text")
                .build();
        lookupDao.save(testEntity);
        assertNotNull(lookupDao.get("testId")
                .orElse(null));
        assertTrue(lookupDao.delete("testId"));
        assertNull(lookupDao.get("testId")
                                  .orElse(null));
    }

    @Test
    public void testCount() throws Exception {
        final var querySpec = new QuerySpec<TestEntity, TestEntity>() {
            @Override
            public void apply(Root<TestEntity> queryRoot, CriteriaQuery<TestEntity> query, CriteriaBuilder criteriaBuilder) {
                query.where(criteriaBuilder.equal(queryRoot.get("text"), "TEST_TYPE"));
            }
        };


        assertEquals(
                0L,
                (long) lookupDao.count(querySpec).stream().reduce(0L, Long::sum)
        );

        TestEntity testEntity = TestEntity.builder()
                .externalId("testId2")
                .text("TEST_TYPE")
                .build();
        lookupDao.save(testEntity);

        testEntity.setExternalId("testId3");
        lookupDao.save(testEntity);

        assertEquals(
                2L,
                (long) lookupDao.count(querySpec).stream().reduce(0L, Long::sum)
        );


        lookupDao.delete("testId2");
        assertEquals(
                1L,
                (long) lookupDao.count(querySpec).stream().reduce(0L, Long::sum)
        );
    }
}