package io.appform.dropwizard.sharding.dao;

import io.appform.dropwizard.sharding.dao.operations.lookupdao.readonlycontext.ReadOnlyForLookupDao;
import io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig;
import io.appform.dropwizard.sharding.utils.TransactionHandler;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ReadOnlyLazyLoadTest {

    @Entity
    @Table(name = "ro_lazy_parents")
    @Getter
    @Setter
    @NoArgsConstructor
    static class LazyParent {
        @Id
        @Column(name = "id")
        private String id;

        @OneToMany(mappedBy = "parent", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
        private List<LazyChild> children = new ArrayList<>();

        LazyParent(final String id) {
            this.id = id;
        }

        void addChild(final LazyChild child) {
            child.setParent(this);
            children.add(child);
        }
    }

    @Entity
    @Table(name = "ro_lazy_children")
    @Getter
    @Setter
    @NoArgsConstructor
    static class LazyChild {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @Column(name = "name")
        private String name;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "parent_id", nullable = false)
        private LazyParent parent;

        LazyChild(final String name) {
            this.name = name;
        }
    }

    private SessionFactory sessionFactory;

    @BeforeEach
    void setUp() {
        final var configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", TestDatabaseConfig.dialect());
        configuration.setProperty("hibernate.connection.driver_class", TestDatabaseConfig.driverClass());
        configuration.setProperty("hibernate.connection.url",
                TestDatabaseConfig.url("ro_lazy_load_" + System.nanoTime()));
        TestDatabaseConfig.applyCredentials(configuration);
        configuration.setProperty("hibernate.hbm2ddl.auto", "create");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.addAnnotatedClass(LazyParent.class);
        configuration.addAnnotatedClass(LazyChild.class);
        final var serviceRegistry = new StandardServiceRegistryBuilder()
                .applySettings(configuration.getProperties())
                .build();
        sessionFactory = configuration.buildSessionFactory(serviceRegistry);

        final var writeHandler = new TransactionHandler(sessionFactory, false);
        writeHandler.beforeStart();
        try {
            final var parent = new LazyParent("p1");
            parent.addChild(new LazyChild("c1"));
            parent.addChild(new LazyChild("c2"));
            writeHandler.getSession().persist(parent);
            writeHandler.afterEnd();
        } catch (RuntimeException e) {
            writeHandler.onError();
            throw e;
        }
    }

    @AfterEach
    void tearDown() {
        if (sessionFactory != null) {
            sessionFactory.close();
        }
    }

    @Test
    void testReadOnlyContextSupportsBothLazyTraversalAndCollectionReplacement() {
        final var lazyCount = new AtomicInteger();
        final var readHandler = new TransactionHandler(sessionFactory, true);
        readHandler.beforeStart();
        final LazyParent loaded;
        try {
            final var session = readHandler.getSession();
            final var ctx = ReadOnlyForLookupDao.<LazyParent>builder()
                    .key("p1")
                    .getter(k -> session.find(LazyParent.class, k))
                    .operations(List.of(
                            // 1. Traversing a LAZY collection must work (no LazyInitializationException).
                            parent -> lazyCount.set(parent.getChildren().size()),
                            // 2. Replacing the mapped collection (readAugmentParent contract) must not
                            //    fail on commit with "Immutable collection dereferenced by owner".
                            parent -> parent.setChildren(List.of(new LazyChild("augmented")))
                    ))
                    .build();
            loaded = ctx.apply(session);
            readHandler.afterEnd();
        } catch (RuntimeException e) {
            readHandler.onError();
            throw e;
        }

        assertNotNull(loaded);
        assertEquals(2, lazyCount.get());
        assertEquals(1, loaded.getChildren().size());
        assertEquals("augmented", loaded.getChildren().get(0).getName());
    }
}
