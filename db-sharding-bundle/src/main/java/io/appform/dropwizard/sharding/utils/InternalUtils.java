package io.appform.dropwizard.sharding.utils;

import io.appform.dropwizard.sharding.query.QuerySpec;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import lombok.SneakyThrows;
import lombok.experimental.UtilityClass;
import lombok.val;
import org.hibernate.Session;
import org.hibernate.query.Query;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;

/**
 * Utilities for internal use
 */
@UtilityClass
public class InternalUtils {
    @SneakyThrows
    @SuppressWarnings("unchecked")
    public static <T extends Serializable> T cloneObject(final T input) {
        try (val bos = new ByteArrayOutputStream(); val os = new ObjectOutputStream(bos)) {
            os.writeObject(input);
            os.flush();

            try(val ois = new ObjectInputStream(new ByteArrayInputStream(bos.toByteArray()))) {
                return (T) ois.readObject();
            }
        }
    }

    /**
     * Builds a JPA criteria query from the provided {@link QuerySpec}.
     *
     * <p>Plan caching is disabled on the returned query. Hibernate 6.6 keys criteria query
     * plan cache entries by {@code SqmStatement} object identity, so a freshly built
     * {@code CriteriaQuery} can never produce a cache hit; caching it would only evict useful
     * entries and add cache lock contention (see issue #206). Structural criteria plan caching
     * is available from Hibernate ORM 7.2 onwards.</p>
     *
     * @param session     the Hibernate session to build the query in.
     * @param entityClass the entity class the query selects.
     * @param querySpec   the caller-owned specification applied to the query.
     * @return the built query, with plan caching disabled.
     */
    public  <T> Query<T> createQuery(
        final Session session,
        final Class<T> entityClass,
        final QuerySpec<T, T> querySpec) {
        CriteriaBuilder builder = session.getCriteriaBuilder();
        CriteriaQuery<T> criteria = builder.createQuery(entityClass);
        Root<T> root = criteria.from(entityClass);
        querySpec.apply(root, criteria, builder);
        val query = session.createQuery(criteria);
        query.setQueryPlanCacheable(false);
        return query;
    }
}
