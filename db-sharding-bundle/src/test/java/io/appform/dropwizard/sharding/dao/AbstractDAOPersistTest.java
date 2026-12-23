package io.appform.dropwizard.sharding.dao;

import io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.Configuration;
import org.hibernate.context.internal.ManagedSessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AbstractDAOPersistTest {

    @Entity
    @Table(name = "assigned_id_parents")
    @Getter
    @Setter
    @NoArgsConstructor
    static class AssignedIdParent {
        @Id
        @Column(name = "id")
        private String id;

        @Column(name = "label")
        private String label;

        @Column(name = "pre_persist_marker")
        private String prePersistMarker;

        @OneToMany(mappedBy = "parent", cascade = CascadeType.ALL, fetch = FetchType.EAGER)
        private List<GeneratedIdChild> children = new ArrayList<>();

        @Transient
        private int prePersistCount;

        AssignedIdParent(final String id, final String label) {
            this.id = id;
            this.label = label;
        }

        @PrePersist
        void onPrePersist() {
            prePersistCount++;
            prePersistMarker = "initialized";
        }

        void addChild(final GeneratedIdChild child) {
            child.setParent(this);
            children.add(child);
        }
    }

    @Entity
    @Table(name = "generated_id_children")
    @Getter
    @Setter
    @NoArgsConstructor
    static class GeneratedIdChild {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @Column(name = "name")
        private String name;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "parent_id", nullable = false)
        private AssignedIdParent parent;

        GeneratedIdChild(final String name) {
            this.name = name;
        }
    }

    static class AssignedIdParentDao extends AbstractDAO<AssignedIdParent> {
        AssignedIdParentDao(final SessionFactory sessionFactory) {
            super(sessionFactory);
        }

        AssignedIdParent save(final AssignedIdParent entity) {
            return persist(entity);
        }

        AssignedIdParent findById(final String id) {
            return get(id);
        }
    }

    private SessionFactory sessionFactory;
    private AssignedIdParentDao dao;

    @BeforeEach
    void setUp() {
        final var configuration = new Configuration();
        configuration.setProperty("hibernate.dialect", TestDatabaseConfig.dialect());
        configuration.setProperty("hibernate.connection.driver_class", TestDatabaseConfig.driverClass());
        configuration.setProperty("hibernate.connection.url",
                TestDatabaseConfig.url("abstract_dao_persist_" + System.nanoTime()));
        TestDatabaseConfig.applyCredentials(configuration);
        configuration.setProperty("hibernate.hbm2ddl.auto", "create");
        configuration.setProperty("hibernate.current_session_context_class", "managed");
        configuration.addAnnotatedClass(AssignedIdParent.class);
        configuration.addAnnotatedClass(GeneratedIdChild.class);
        final var serviceRegistry = new StandardServiceRegistryBuilder()
                .applySettings(configuration.getProperties())
                .build();
        sessionFactory = configuration.buildSessionFactory(serviceRegistry);
        dao = new AssignedIdParentDao(sessionFactory);
    }

    @AfterEach
    void tearDown() {
        if (sessionFactory != null) {
            sessionFactory.close();
        }
    }

    private <T> T inTransaction(final Supplier<T> action) {
        try (var session = sessionFactory.openSession()) {
            ManagedSessionContext.bind(session);
            final var tx = session.beginTransaction();
            try {
                final var result = action.get();
                tx.commit();
                return result;
            } catch (RuntimeException e) {
                tx.rollback();
                throw e;
            } finally {
                ManagedSessionContext.unbind(sessionFactory);
            }
        }
    }

    @Test
    void testAssignedIdEntityTriggersPrePersistOnInsertAndUpdatesWhenDetached() {
        final var entity = new AssignedIdParent("p1", "initial");

        inTransaction(() -> dao.save(entity));
        assertEquals(1, entity.getPrePersistCount());
        assertEquals("initialized", entity.getPrePersistMarker());

        entity.setLabel("updated");
        inTransaction(() -> dao.save(entity));
        assertEquals(1, entity.getPrePersistCount());

        final var reloaded = inTransaction(() -> dao.findById("p1"));
        assertNotNull(reloaded);
        assertEquals("updated", reloaded.getLabel());
        assertEquals("initialized", reloaded.getPrePersistMarker());
    }

    @Test
    void testAssignedIdParentWithNewCascadeChildPersistsBoth() {
        final var parent = new AssignedIdParent("p2", "with-child");
        final var child = new GeneratedIdChild("c1");
        parent.addChild(child);

        inTransaction(() -> dao.save(parent));
        assertNotNull(child.getId());

        final var reloaded = inTransaction(() -> dao.findById("p2"));
        assertNotNull(reloaded);
        assertEquals(1, reloaded.getChildren().size());
        assertEquals("c1", reloaded.getChildren().get(0).getName());
        assertEquals(child.getId(), reloaded.getChildren().get(0).getId());
    }
}
