package io.appform.dropwizard.sharding.dao.partition;

import com.google.common.base.Preconditions;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.query.QuerySpec;
import lombok.Value;
import org.apache.commons.beanutils.BeanUtils;
import org.apache.commons.beanutils.PropertyUtils;
import org.hibernate.criterion.DetachedCriteria;

import javax.persistence.criteria.Predicate;

/**
 * Builds the partition restricted query for children of a parent entity from a
 * {@link RelationalDao.QueryFilterSpec}. Mirrors the precedence used by the non partitioned contexts:
 * association mapping, then query spec, then criteria.
 */
final class ChildQueries {

    private ChildQueries() {
    }

    @Value
    static class ChildQuery<U> {
        DetachedCriteria criteria;
        QuerySpec<U, U> querySpec;
    }

    static <T, U> ChildQuery<U> build(final T parent,
                                      final RelationalDao.QueryFilterSpec<U> filterSpec,
                                      final PartitionSpec<U> childPartitionSpec,
                                      final Object partitionValue) {
        if (filterSpec.getAssociationMappingSpecs() != null) {
            final QuerySpec<U, U> associationSpec = (root, query, cb) -> {
                final Predicate[] predicates = filterSpec.getAssociationMappingSpecs().stream()
                        .map(spec -> cb.equal(root.get(spec.getChildMappingKey()),
                                parentValue(parent, spec.getParentMappingKey())))
                        .toArray(Predicate[]::new);
                query.where(predicates);
            };
            return new ChildQuery<>(null, childPartitionSpec.apply(associationSpec, partitionValue));
        }
        if (filterSpec.getQuerySpec() != null) {
            return new ChildQuery<>(null, childPartitionSpec.apply(filterSpec.getQuerySpec(), partitionValue));
        }
        if (filterSpec.getCriteria() != null) {
            return new ChildQuery<>(childPartitionSpec.apply(filterSpec.getCriteria(), partitionValue), null);
        }
        throw new UnsupportedOperationException("Missing queryFilterSpec provided.");
    }

    private static String parentValue(final Object parent, final String key) {
        try {
            Preconditions.checkArgument(PropertyUtils.isReadable(parent, key), "Missing property in bean");
            return BeanUtils.getProperty(parent, key);
        } catch (Exception e) {
            throw new RuntimeException("Error while reading association parent value", e);
        }
    }
}
