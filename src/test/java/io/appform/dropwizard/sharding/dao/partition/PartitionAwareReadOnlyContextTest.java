package io.appform.dropwizard.sharding.dao.partition;

import com.google.common.collect.Lists;
import io.appform.dropwizard.sharding.DBShardingBundleBase;
import io.appform.dropwizard.sharding.ShardInfoProvider;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.appform.dropwizard.sharding.dao.LookupDao;
import io.appform.dropwizard.sharding.dao.MultiTenantLookupDao;
import io.appform.dropwizard.sharding.dao.MultiTenantRelationalDao;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.dao.interceptors.TimerObserver;
import io.appform.dropwizard.sharding.dao.listeners.LoggingListener;
import io.appform.dropwizard.sharding.observers.TransactionObserver;
import io.appform.dropwizard.sharding.observers.internal.ListenerTriggeringObserver;
import io.appform.dropwizard.sharding.sharding.BalancedShardManager;
import io.appform.dropwizard.sharding.sharding.LookupKey;
import io.appform.dropwizard.sharding.sharding.ShardManager;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.val;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.hibernate.criterion.DetachedCriteria;
import org.hibernate.criterion.Restrictions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.Transient;
import javax.persistence.UniqueConstraint;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartitionAwareReadOnlyContextTest {

    private static final String KEY = "CMP1";
    private static final int WEEK_10 = 10;
    private static final int WEEK_11 = 11;

    private final List<SessionFactory> sessionFactories = Lists.newArrayList();
    private PartitionAwareLookupDao<Company, Integer> companyLookupDao;
    private PartitionAwareRelationalDao<Company, Integer> companyRelationalDao;
    private PartitionAwareRelationalDao<Department, Integer> departmentDao;
    private PartitionAwareRelationalDao<Ceo, Integer> ceoDao;
    private RelationalDao<Audit> auditDao;

    private static final RelationalDao.QueryFilterSpec<Department> DEPARTMENTS_BY_ASSOCIATION =
            RelationalDao.QueryFilterSpec.<Department>builder()
                    .associationMappingSpecs(Lists.newArrayList(RelationalDao.AssociationMappingSpec.builder()
                            .childMappingKey("companyExtId").parentMappingKey("companyUsageId").build()))
                    .build();

    private SessionFactory buildSessionFactory(final String dbName) {
        val configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver");
        configuration.setProperty("hibernate.connection.url", "jdbc:h2:mem:" + dbName);
        configuration.setProperty("hibernate.hbm2ddl.auto", "create");
        configuration.setProperty("hibernate.show_sql", "true");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.addAnnotatedClass(Company.class);
        configuration.addAnnotatedClass(Department.class);
        configuration.addAnnotatedClass(Ceo.class);
        configuration.addAnnotatedClass(Audit.class);
        return configuration.buildSessionFactory(
                new StandardServiceRegistryBuilder().applySettings(configuration.getProperties()).build());
    }

    private <E> RelationalDao<E> relationalDao(final Class<E> clazz,
                                               final ShardManager shardManager,
                                               final TransactionObserver observer) {
        val ns = DBShardingBundleBase.DEFAULT_NAMESPACE;
        return new RelationalDao<>(ns, new MultiTenantRelationalDao<>(Map.of(ns, sessionFactories), clazz,
                Map.of(ns, shardManager), Map.of(ns, new ShardingBundleOptions()),
                Map.of(ns, new ShardInfoProvider("default")), new TimerObserver(observer)));
    }

    @BeforeEach
    void before() {
        for (int i = 0; i < 2; i++) {
            sessionFactories.add(buildSessionFactory(String.format("partition_db_%d", i)));
        }
        val ns = DBShardingBundleBase.DEFAULT_NAMESPACE;
        val shardManager = new BalancedShardManager(sessionFactories.size());
        val observer = new ListenerTriggeringObserver().addListener(new LoggingListener());
        val lookupDao = new LookupDao<>(ns, new MultiTenantLookupDao<>(Map.of(ns, sessionFactories), Company.class,
                Map.of(ns, shardManager), Map.of(ns, new ShardingBundleOptions()),
                Map.of(ns, new ShardInfoProvider("default")), new TimerObserver(observer)));
        companyLookupDao = new PartitionAwareLookupDao<>(lookupDao, Company.class);
        companyRelationalDao = new PartitionAwareRelationalDao<>(
                relationalDao(Company.class, shardManager, observer), Company.class);
        departmentDao = new PartitionAwareRelationalDao<>(
                relationalDao(Department.class, shardManager, observer), Department.class);
        ceoDao = new PartitionAwareRelationalDao<>(relationalDao(Ceo.class, shardManager, observer), Ceo.class);
        auditDao = relationalDao(Audit.class, shardManager, observer);
        generateData();
    }

    @AfterEach
    void after() {
        sessionFactories.forEach(SessionFactory::close);
    }

    private void generateData() {
        // Same business key in two partitions; only the matching partition must ever be read
        for (val week : List.of(WEEK_10, WEEK_11)) {
            companyRelationalDao.getDelegate().save(KEY, Company.builder()
                    .companyUsageId(KEY).name("COMP-" + week).partitionId(week).build(), c -> c);
            for (val name : List.of("ENG", "FIN")) {
                departmentDao.getDelegate().save(KEY, Department.builder()
                        .name(name + "-" + week).companyExtId(KEY).partitionId(week).build(), d -> d);
            }
            ceoDao.getDelegate().save(KEY, Ceo.builder()
                    .name("CEO-" + week).companyExtId(KEY).partitionId(week).build(), c -> c);
        }
    }

    private static List<String> names(final List<Department> departments) {
        return departments.stream().map(Department::getName).sorted().collect(java.util.stream.Collectors.toList());
    }

    @Test
    void relationalParentInheritsPartitionToChildren() {
        val ceoSpec = RelationalDao.QueryFilterSpec.<Ceo>builder()
                .associationMappingSpecs(DEPARTMENTS_BY_ASSOCIATION.getAssociationMappingSpecs()).build();
        val companies = companyRelationalDao.readOnlyExecutor(KEY, WEEK_11,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)), 0, 10)
                .readAugmentParent(departmentDao, DEPARTMENTS_BY_ASSOCIATION, 0, Integer.MAX_VALUE,
                        Company::setDepartments, Company::getPartitionId)
                .readAugmentParent(ceoDao, ceoSpec, 0, Integer.MAX_VALUE,
                        (c, ceos) -> c.setCeo(ceos.get(0)), Company::getPartitionId)
                .execute().orElseThrow();

        assertEquals(1, companies.size());
        val company = companies.get(0);
        assertEquals("COMP-11", company.getName());
        assertEquals(List.of("ENG-11", "FIN-11"), names(company.getDepartments()));
        assertEquals("CEO-11", company.getCeo().getName());
    }

    @Test
    void childFilteredByQuerySpecKeepsPartition() {
        val spec = RelationalDao.QueryFilterSpec.<Department>builder()
                .querySpec((root, query, cb) -> query.where(cb.like(root.get("name"), "ENG%"))).build();
        val result = companyRelationalDao.readOnlyExecutor(KEY, WEEK_10,
                        (root, query, cb) -> query.where(cb.equal(root.get("companyUsageId"), KEY)), 0, 10)
                .readAugmentParent(departmentDao, spec, 0, 10, Company::setDepartments, Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals(List.of("ENG-10"), names(result.get(0).getDepartments()));
    }

    @Test
    void criteriaIsPartitionedWithoutBeingMutated() {
        val spec = RelationalDao.QueryFilterSpec.<Department>builder()
                .criteria(DetachedCriteria.forClass(Department.class).add(Restrictions.like("name", "FIN%")))
                .build();
        val parentCriteria = DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY));
        // same criteria objects reused for both partitions
        for (val week : List.of(WEEK_10, WEEK_11)) {
            val result = companyRelationalDao.readOnlyExecutor(KEY, week, parentCriteria, 0, 10)
                    .readAugmentParent(departmentDao, spec, 0, 10, Company::setDepartments, Company::getPartitionId)
                    .execute().orElseThrow();
            assertEquals(1, result.size());
            assertEquals(List.of("FIN-" + week), names(result.get(0).getDepartments()));
        }
    }

    @Test
    void lookupParentInheritsPartitionToChildren() throws Exception {
        companyLookupDao.getDelegate().save(Company.builder()
                .companyUsageId("LK1").name("LOOKUP-10").partitionId(WEEK_10).build());
        companyLookupDao.getDelegate().save(Company.builder()
                .companyUsageId("LK1").name("LOOKUP-11").partitionId(WEEK_11).build());
        for (val week : List.of(WEEK_10, WEEK_11)) {
            departmentDao.getDelegate().save("LK1", Department.builder()
                    .name("OPS-" + week).companyExtId("LK1").partitionId(week).build(), d -> d);
        }

        val company = companyLookupDao.readOnlyExecutor("LK1", WEEK_11)
                .readAugmentParent(departmentDao, DEPARTMENTS_BY_ASSOCIATION, 0, 10,
                        Company::setDepartments, Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals("LOOKUP-11", company.getName());
        assertEquals(List.of("OPS-11"), names(company.getDepartments()));
        assertEquals("LOOKUP-10", companyLookupDao.get("LK1", WEEK_10).orElseThrow().getName());
        assertFalse(companyLookupDao.get("LK1", 99).isPresent());
    }

    @Test
    void lookupReadOneAugmentParentFetchesSingleChildInPartition() throws Exception {
        companyLookupDao.getDelegate().save(Company.builder()
                .companyUsageId("LK2").name("LOOKUP-11").partitionId(WEEK_11).build());
        for (val week : List.of(WEEK_10, WEEK_11)) {
            for (val name : List.of("A", "B")) {
                departmentDao.getDelegate().save("LK2", Department.builder()
                        .name(name + "-" + week).companyExtId("LK2").partitionId(week).build(), d -> d);
            }
        }
        val company = companyLookupDao.readOnlyExecutor("LK2", WEEK_11)
                .readOneAugmentParent(departmentDao, DEPARTMENTS_BY_ASSOCIATION,
                        Company::setDepartments, Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals(1, company.getDepartments().size());
        assertTrue(company.getDepartments().get(0).getName().endsWith("-11"));
    }

    @Test
    void explicitPartitionIsAppliedOnDirectReads() throws Exception {
        val inWeek10 = companyRelationalDao.select(KEY, WEEK_10,
                (root, query, cb) -> query.where(cb.equal(root.get("companyUsageId"), KEY)), 0, 10);
        assertEquals(1, inWeek10.size());
        val id = inWeek10.get(0).getCompanyId();
        assertEquals("COMP-10", companyRelationalDao.get(KEY, WEEK_10, id).orElseThrow().getName());
        assertFalse(companyRelationalDao.exists(KEY, WEEK_11, id));
        assertEquals(2, departmentDao.select(KEY, WEEK_10, DetachedCriteria.forClass(Department.class), 0, 10).size());
        assertEquals(2L, departmentDao.count(KEY, WEEK_11, DetachedCriteria.forClass(Department.class)));
        assertTrue(companyLookupDao.get("missing", WEEK_10).isEmpty());
    }

    @Test
    void nullPartitionIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> departmentDao.select(KEY, null,
                DetachedCriteria.forClass(Department.class), 0, 10));
        assertThrows(IllegalArgumentException.class, () -> companyLookupDao.get(KEY, null));

        val parentWithoutPartition = companyRelationalDao.readOnlyExecutor(KEY, WEEK_10,
                        DetachedCriteria.forClass(Company.class), 0, 10)
                .readAugmentParent(departmentDao, DEPARTMENTS_BY_ASSOCIATION, 0, 10,
                        Company::setDepartments, c -> null);
        assertThrows(Exception.class, parentWithoutPartition::execute);
    }

    private List<String> deptNames(final int week) throws Exception {
        return names(departmentDao.select(KEY, week,
                DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY)), 0, 10));
    }

    @Test
    void relationalDirectUpdateTouchesOnlyGivenPartition() throws Exception {
        val criteria = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        departmentDao.updateAll(KEY, WEEK_11, 0, 10, criteria, d -> {
            d.setName(d.getName() + "-X");
            return d;
        });
        assertEquals(List.of("ENG-11-X", "FIN-11-X"), deptNames(WEEK_11));
        assertEquals(List.of("ENG-10", "FIN-10"), deptNames(WEEK_10));
    }

    @Test
    void relationalSaveWithoutPartitionIsRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> departmentDao.save(KEY,
                Department.builder().name("BAD").companyExtId(KEY).build()));
        assertThrows(IllegalArgumentException.class, () -> departmentDao.saveAll(KEY, List.of(
                Department.builder().name("OK").companyExtId(KEY).partitionId(WEEK_10).build(),
                Department.builder().name("BAD").companyExtId(KEY).build())));
        assertEquals(List.of("ENG-10", "FIN-10"), deptNames(WEEK_10));
    }

    @Test
    void lockedContextChildWritesInheritParentPartition() throws Exception {
        val byName = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        companyRelationalDao.lockAndGetExecutor(KEY, WEEK_11,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)))
                .update(departmentDao, byName, d -> {
                    d.setName(d.getName() + "-U");
                    return d;
                }, () -> true, Company::getPartitionId)
                .save(departmentDao, c -> Department.builder().name("NEW").companyExtId(KEY)
                        .partitionId(c.getPartitionId()).build())
                .execute();
        assertEquals(List.of("ENG-11-U", "FIN-11-U", "NEW"), deptNames(WEEK_11));
        assertEquals(List.of("ENG-10", "FIN-10"), deptNames(WEEK_10));
    }

    @Test
    void lockedContextSaveWithoutPartitionIsRejected() throws Exception {
        val ctx = companyRelationalDao.lockAndGetExecutor(KEY, WEEK_10,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)))
                .save(departmentDao, c -> Department.builder().name("BAD").companyExtId(KEY).build());
        assertThrows(Exception.class, ctx::execute);
        assertEquals(List.of("ENG-10", "FIN-10"), deptNames(WEEK_10));
    }

    @Test
    void lookupWritesAreScopedToPartition() throws Exception {
        companyLookupDao.updateInLock(KEY, WEEK_11, c -> {
            val company = c.orElseThrow();
            company.setName("UPDATED");
            return company;
        });
        assertEquals("UPDATED", companyLookupDao.get(KEY, WEEK_11).orElseThrow().getName());
        assertEquals("COMP-10", companyLookupDao.get(KEY, WEEK_10).orElseThrow().getName());

        companyLookupDao.lockAndGetExecutor(KEY, WEEK_10)
                .mutate(c -> c.setName("LOCKED")).execute();
        assertEquals("LOCKED", companyLookupDao.get(KEY, WEEK_10).orElseThrow().getName());
        assertEquals("UPDATED", companyLookupDao.get(KEY, WEEK_11).orElseThrow().getName());

        assertTrue(companyLookupDao.delete(KEY, WEEK_10));
        assertFalse(companyLookupDao.get(KEY, WEEK_10).isPresent());
        assertTrue(companyLookupDao.get(KEY, WEEK_11).isPresent());

        assertThrows(IllegalArgumentException.class,
                () -> companyLookupDao.save(Company.builder().companyUsageId("X").name("n").build()));
    }

    @Test
    void parityReadsAreScopedToPartition() throws Exception {
        assertEquals(1, companyLookupDao.get(List.of(KEY), WEEK_11).size());
        assertEquals("COMP-11", companyLookupDao.get(List.of(KEY), WEEK_11).get(0).getName());
        assertEquals("COMP-10", companyLookupDao.get(KEY, WEEK_10, Company::getName));
        assertEquals("COMP-10", companyLookupDao.readOnlyExecutor(KEY, WEEK_10, c -> c).execute().orElseThrow().getName());

        val byCompany = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        assertEquals(2, departmentDao.scatterGather(WEEK_10, byCompany, 0, 10).size());
        assertEquals(2, departmentDao.run(WEEK_10, byCompany).values().stream().mapToInt(List::size).sum());
        assertEquals("COMP-11", companyRelationalDao.readOnlyExecutor(KEY, WEEK_11, companyLookupDao.get(KEY, WEEK_11).orElseThrow().getCompanyId()).execute().orElseThrow()
                .get(0).getName());
    }

    @Test
    void lookupContextAugmentsWithCriteriaAndQuerySpecFactory() throws Exception {
        val byCompany = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        val c1 = companyLookupDao.readOnlyExecutor(KEY, WEEK_11)
                .readAugmentParent(departmentDao, byCompany, 0, 10, Company::setDepartments,
                        Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals(List.of("ENG-11", "FIN-11"), names(c1.getDepartments()));

        val c2 = companyLookupDao.readOnlyExecutor(KEY, WEEK_10)
                .readAugmentParent(departmentDao,
                        (Company c) -> (root, query, cb) -> query.where(cb.equal(root.get("companyExtId"), KEY)),
                        0, 10, Company::setDepartments, c -> true, Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals(List.of("ENG-10", "FIN-10"), names(c2.getDepartments()));
    }

    @Test
    void scrollAndCreateOrUpdateAreScopedToPartition() throws Exception {
        val byCompany = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        val down = departmentDao.scrollDown(WEEK_10, byCompany, null, 10, "id");
        assertEquals(List.of("ENG-10", "FIN-10"), names(down.getResult()));
        val up = departmentDao.scrollUp(WEEK_11, byCompany, null, 10, "id");
        assertEquals(List.of("ENG-11", "FIN-11"), names(up.getResult()));

        val byName = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("name", "ENG-11"));
        // update path: the updater must not change a field used in the selection criteria, because the dao
        // re-reads the entity with that criteria and Optional.of() rejects a miss (same as RelationalDao)
        val byEng11 = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("name", "ENG-11"));
        departmentDao.createOrUpdate(KEY, WEEK_11, byEng11, d -> {
            d.setCompanyExtId("CMP1");
            return d;
        }, () -> Department.builder().name("NEW").companyExtId(KEY).partitionId(WEEK_11).build());
        assertEquals(List.of("ENG-11", "FIN-11"), deptNames(WEEK_11));
        // ENG-11 exists only in week 11, so week 10 does not match it and creates a new entity
        departmentDao.createOrUpdate(KEY, WEEK_10, byName, d -> d,
                () -> Department.builder().name("NEW-10").companyExtId(KEY).partitionId(WEEK_10).build());
        assertEquals(List.of("ENG-11", "FIN-11"), deptNames(WEEK_11));
        assertEquals(List.of("ENG-10", "FIN-10", "NEW-10"), deptNames(WEEK_10));

        assertThrows(IllegalArgumentException.class, () -> departmentDao.createOrUpdate(KEY, WEEK_10,
                DetachedCriteria.forClass(Department.class).add(Restrictions.eq("name", "zzz")), d -> d,
                () -> Department.builder().name("BAD").companyExtId(KEY).build()));
    }

    @Test
    void lookupCreateOrUpdateIsScopedToPartition() throws Exception {
        companyLookupDao.createOrUpdate(KEY, WEEK_11, c -> {
            c.setName("CU");
            return c;
        }, () -> Company.builder().companyUsageId(KEY).name("never").partitionId(WEEK_11).build());
        assertEquals("CU", companyLookupDao.get(KEY, WEEK_11).orElseThrow().getName());
        assertEquals("COMP-10", companyLookupDao.get(KEY, WEEK_10).orElseThrow().getName());
        assertThrows(IllegalArgumentException.class, () -> companyLookupDao.createOrUpdate("NOPE", WEEK_10, c -> c,
                () -> Company.builder().companyUsageId("NOPE").name("n").build()));
    }

    @Test
    void unsupportedOperationsFailExplicitly() {
        assertThrows(UnsupportedOperationException.class,
                () -> companyLookupDao.updateUsingQuery(KEY, WEEK_10, null));
        assertThrows(UnsupportedOperationException.class,
                () -> companyLookupDao.runInSession(KEY, WEEK_10, s -> s));
        assertThrows(UnsupportedOperationException.class,
                () -> departmentDao.updateUsingQuery(KEY, WEEK_10, null));
        assertThrows(UnsupportedOperationException.class,
                () -> departmentDao.runInSession(KEY, WEEK_10, s -> s));
    }

    @Test
    void lockedContextChildMustMatchParentPartition() throws Exception {
        val parentCriteria = DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY));
        val mismatch = companyRelationalDao.lockAndGetExecutor(KEY, WEEK_10, parentCriteria)
                .save(departmentDao, c -> Department.builder().name("X").companyExtId(KEY).partitionId(WEEK_11)
                        .build(), Company::getPartitionId);
        assertThrows(Exception.class, mismatch::execute);
        assertEquals(List.of("ENG-10", "FIN-10"), deptNames(WEEK_10));
        assertEquals(List.of("ENG-11", "FIN-11"), deptNames(WEEK_11));

        companyRelationalDao.lockAndGetExecutor(KEY, WEEK_10, parentCriteria)
                .saveAll(departmentDao, c -> List.of(Department.builder().name("OK").companyExtId(KEY)
                        .partitionId(WEEK_10).build()), Company::getPartitionId)
                .execute();
        assertEquals(List.of("ENG-10", "FIN-10", "OK"), deptNames(WEEK_10));
    }

    @Test
    void multiTenantDaosDelegateToTenantBoundPartitionAwareDaos() throws Exception {
        val ns = DBShardingBundleBase.DEFAULT_NAMESPACE;
        val shardManager = new BalancedShardManager(sessionFactories.size());
        val multiLookup = new MultiTenantPartitionAwareLookupDao<Company, Integer>(
                new MultiTenantLookupDao<>(Map.of(ns, sessionFactories), Company.class,
                        Map.of(ns, shardManager), Map.of(ns, new ShardingBundleOptions()),
                        Map.of(ns, new ShardInfoProvider("default")),
                        new TimerObserver(new ListenerTriggeringObserver().addListener(new LoggingListener()))),
                Company.class);
        assertEquals("COMP-11", multiLookup.forTenant(ns).get(KEY, WEEK_11).orElseThrow().getName());
        assertEquals(multiLookup.forTenant(ns), multiLookup.forTenant(ns));
        assertThrows(IllegalArgumentException.class, () -> multiLookup.forTenant(ns).get(KEY, null));
    }

    @Test
    void parentReadWithoutKnownPartitionStillPartitionsChildren() {
        val companies = companyRelationalDao.readOnlyExecutorAcrossPartitions(KEY,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)), 0, 10)
                .readAugmentParent(departmentDao, DEPARTMENTS_BY_ASSOCIATION, 0, Integer.MAX_VALUE,
                        Company::setDepartments, Company::getPartitionId)
                .execute().orElseThrow();
        assertEquals(2, companies.size());
        companies.forEach(c -> assertEquals(
                List.of("ENG-" + c.getPartitionId(), "FIN-" + c.getPartitionId()), names(c.getDepartments())));
    }

    @Test
    void unrelatedEntitiesInSameContextCanShareOrDifferInPartition() {
        val ceoByKey = RelationalDao.QueryFilterSpec.<Ceo>builder()
                .criteria(DetachedCriteria.forClass(Ceo.class).add(Restrictions.eq("companyExtId", KEY))).build();
        val captured = new java.util.concurrent.atomic.AtomicReference<List<Ceo>>();
        val sameCeo = new java.util.concurrent.atomic.AtomicReference<List<Ceo>>();
        companyRelationalDao.readOnlyExecutor(KEY, WEEK_11,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)), 0, 10)
                // same partition as the parent
                .readAugmentParent(ceoDao, ceoByKey, 0, 10, (c, ceos) -> sameCeo.set(ceos),
                        Company::getPartitionId)
                // different partition, supplied explicitly
                .readAugmentParent(ceoDao, ceoByKey, 0, 10, (c, ceos) -> captured.set(ceos), c -> WEEK_10)
                .execute();
        assertEquals("CEO-11", sameCeo.get().get(0).getName());
        assertEquals("CEO-10", captured.get().get(0).getName());
    }

    @Test
    void partitionAgnosticChildReadIgnoresPartition() throws Exception {
        val all = new java.util.concurrent.atomic.AtomicReference<List<Department>>();
        companyRelationalDao.readOnlyExecutor(KEY, WEEK_11,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)), 0, 10)
                .readAugmentParent(departmentDao.getDelegate(), DEPARTMENTS_BY_ASSOCIATION, 0, 100,
                        (c, deps) -> all.set(deps))
                .execute();
        assertEquals(deptNames(WEEK_10).size() + deptNames(WEEK_11).size(), all.get().size());
    }

    @Test
    void partitionAgnosticLockedContextWritesIgnorePartition() throws Exception {
        val byCompany = DetachedCriteria.forClass(Department.class).add(Restrictions.eq("companyExtId", KEY));
        companyRelationalDao.lockAndGetExecutor(KEY, WEEK_11,
                        DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY)))
                .update(departmentDao.getDelegate(), byCompany, d -> {
                    d.setName(d.getName() + "-A");
                    return d;
                }, () -> true)
                .save(departmentDao.getDelegate(), c -> Department.builder().name("NOPART").companyExtId(KEY)
                        .partitionId(WEEK_10).build())
                .execute();
        // the update spans both partitions, and the child need not match the parent's partition
        assertEquals(List.of("ENG-11-A", "FIN-11-A"), deptNames(WEEK_11));
        assertEquals(List.of("ENG-10-A", "FIN-10-A", "NOPART"), deptNames(WEEK_10));
    }

    @Test
    void partitionedParentWithUnpartitionedChild() throws Exception {
        val parentCriteria = DetachedCriteria.forClass(Company.class).add(Restrictions.eq("companyUsageId", KEY));
        val auditSpec = RelationalDao.QueryFilterSpec.<Audit>builder()
                .associationMappingSpecs(DEPARTMENTS_BY_ASSOCIATION.getAssociationMappingSpecs()).build();
        val byCompany = DetachedCriteria.forClass(Audit.class).add(Restrictions.eq("companyExtId", KEY));

        companyRelationalDao.lockAndGetExecutor(KEY, WEEK_11, parentCriteria)
                .save(auditDao, c -> Audit.builder().companyExtId(KEY).note("created").build())
                .execute();
        companyRelationalDao.lockAndGetExecutor(KEY, WEEK_11, parentCriteria)
                .update(auditDao, byCompany, a -> {
                    a.setNote("updated");
                    return a;
                }, () -> false)
                .execute();

        val audits = new java.util.concurrent.atomic.AtomicReference<List<Audit>>();
        companyRelationalDao.readOnlyExecutor(KEY, WEEK_11, parentCriteria, 0, 10)
                .readAugmentParent(auditDao, auditSpec, 0, 10, (c, list) -> audits.set(list))
                .execute();
        assertEquals(1, audits.get().size());
        assertEquals("updated", audits.get().get(0).getNote());
    }

    @Test
    void partitionAttributeResolution() {
        assertThrows(IllegalArgumentException.class, () -> PartitionSpec.of(Plain.class));
        assertEquals("partitionId", PartitionSpec.of(Company.class).getAttribute());
        assertEquals("name", PartitionSpec.of(Plain.class, "name").getAttribute());
        assertThrows(IllegalArgumentException.class, () -> PartitionSpec.of(Plain.class, "nope"));
        // DB column name resolves to the entity attribute
        assertEquals("partitionId", PartitionSpec.of(Company.class, "partition_id").getAttribute());
    }

    @Test
    void partitionValueOfWrongTypeIsRejected() {
        // typed daos reject this at compile time; the runtime check guards raw / unchecked usage
        assertThrows(IllegalArgumentException.class, () -> PartitionSpec.of(Company.class).require("11"));
        assertEquals(11, PartitionSpec.of(Company.class).require(11));
    }

    @Data
    static class Plain {
        private long id;
        private String name;
    }

    @Entity
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @Table(name = "company", uniqueConstraints = @UniqueConstraint(
            columnNames = {"company_usage_id", "partition_id"}))
    public static class Company {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "company_id")
        private long companyId;

        @LookupKey
        @Column(name = "company_usage_id", nullable = false)
        private String companyUsageId;

        @Column(name = "name", nullable = false)
        private String name;

        @PartitionColumn
        @Column(name = "partition_id", nullable = false)
        private Integer partitionId;

        @Transient
        private List<Department> departments;

        @Transient
        private Ceo ceo;
    }

    @Entity
    @Table(name = "audit")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Audit {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "id")
        private long id;

        @Column(name = "company_ext_id", nullable = false)
        private String companyExtId;

        @Column(name = "note")
        private String note;
    }

    @Entity
    @Table(name = "departments")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Department {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "id")
        private long id;

        @Column(name = "name")
        private String name;

        @Column(name = "company_ext_id", nullable = false)
        private String companyExtId;

        @PartitionColumn
        @Column(name = "partition_id", nullable = false)
        private Integer partitionId;
    }

    @Entity
    @Table(name = "ceo")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Ceo {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "id")
        private long id;

        @Column(name = "name")
        private String name;

        @Column(name = "company_ext_id", nullable = false)
        private String companyExtId;

        @PartitionColumn
        @Column(name = "partition_id", nullable = false)
        private Integer partitionId;
    }
}
