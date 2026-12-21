package io.appform.dropwizard.sharding.dao.partition;

import com.google.common.base.Preconditions;
import io.appform.dropwizard.sharding.query.QuerySpec;
import lombok.Getter;
import lombok.NonNull;
import lombok.SneakyThrows;
import org.apache.commons.lang3.ClassUtils;
import org.apache.commons.lang3.reflect.FieldUtils;
import org.hibernate.Criteria;
import org.hibernate.criterion.DetachedCriteria;
import org.hibernate.criterion.Restrictions;
import org.hibernate.internal.util.SerializationHelper;

import javax.persistence.Column;
import javax.persistence.criteria.Predicate;
import java.lang.reflect.Field;
import java.util.function.UnaryOperator;

/**
 * Knows which attribute of an entity is its partition key and how to add the partition predicate to
 * the different query styles supported by the library. This is the single place where the partition
 * clause is injected.
 *
 * @param <T> entity type
 */
public final class PartitionSpec<T> {

    @Getter
    private final Class<T> entityClass;
    @Getter
    private final String attribute;
    private final Class<?> attributeType;

    private PartitionSpec(final Class<T> entityClass, final Field field) {
        this.entityClass = entityClass;
        this.attribute = field.getName();
        this.attributeType = field.getType();
    }

    /**
     * Resolves the partition attribute from the field annotated with {@link PartitionColumn}.
     */
    public static <T> PartitionSpec<T> of(@NonNull final Class<T> entityClass) {
        final var fields = FieldUtils.getFieldsWithAnnotation(entityClass, PartitionColumn.class);
        Preconditions.checkArgument(fields.length != 0,
                "A field of " + entityClass.getSimpleName() + " needs to be annotated with @PartitionColumn");
        Preconditions.checkArgument(fields.length == 1,
                "Only one field of " + entityClass.getSimpleName() + " can be annotated with @PartitionColumn");
        return new PartitionSpec<>(entityClass, fields[0]);
    }

    /**
     * Uses the supplied entity attribute (field) name, or the {@code @Column(name = ...)} of one of its
     * fields, as the partition attribute.
     */
    public static <T> PartitionSpec<T> of(@NonNull final Class<T> entityClass, @NonNull final String attribute) {
        var field = FieldUtils.getField(entityClass, attribute, true);
        if (field == null) {
            field = FieldUtils.getAllFieldsList(entityClass).stream()
                    .filter(f -> f.isAnnotationPresent(Column.class)
                            && attribute.equalsIgnoreCase(f.getAnnotation(Column.class).name()))
                    .findFirst()
                    .orElse(null);
        }
        Preconditions.checkArgument(field != null,
                "No attribute or column " + attribute + " in " + entityClass.getSimpleName());
        return new PartitionSpec<>(entityClass, field);
    }

    /**
     * Partition values are mandatory for partition aware daos.
     */
    public <P> P require(final P partitionValue) {
        Preconditions.checkArgument(partitionValue != null,
                "Partition value for " + entityClass.getSimpleName() + "." + attribute + " must not be null");
        Preconditions.checkArgument(ClassUtils.isAssignable(partitionValue.getClass(), attributeType, true),
                "Partition value of type " + partitionValue.getClass().getSimpleName() + " does not match "
                        + entityClass.getSimpleName() + "." + attribute + " of type "
                        + attributeType.getSimpleName());
        return partitionValue;
    }

    /**
     * Writes must carry a partition value; fails if the entity's partition attribute is null.
     */
    @SneakyThrows
    public <E extends T> E requireOn(final E entity) {
        Preconditions.checkArgument(entity != null, "Entity must not be null");
        require(FieldUtils.readField(entity, attribute, true));
        return entity;
    }

    /**
     * Like {@link #requireOn} but additionally the entity's partition must equal {@code expected}, e.g. the
     * partition of its parent.
     */
    @SneakyThrows
    public <E extends T> E requireOn(final E entity, final Object expected) {
        requireOn(entity);
        final Object actual = FieldUtils.readField(entity, attribute, true);
        Preconditions.checkArgument(actual.equals(require(expected)),
                "Partition " + actual + " of " + entityClass.getSimpleName() + "." + attribute
                        + " does not match the expected partition " + expected);
        return entity;
    }

    /**
     * Returns a copy of the criteria restricted to the partition. The input is not modified so it can be
     * reused across partitions.
     */
    public DetachedCriteria apply(final DetachedCriteria criteria, final Object partitionValue) {
        require(partitionValue);
        return ((DetachedCriteria) SerializationHelper.clone(criteria))
                .add(Restrictions.eq(attribute, partitionValue));
    }

    /**
     * Returns a spec that applies {@code querySpec} and then ANDs the partition predicate to whatever
     * restriction it has set (which may be none).
     */
    public <R> QuerySpec<T, R> apply(final QuerySpec<T, R> querySpec, final Object partitionValue) {
        require(partitionValue);
        return (root, query, criteriaBuilder) -> {
            querySpec.apply(root, query, criteriaBuilder);
            final Predicate partitionPredicate = criteriaBuilder.equal(root.get(attribute), partitionValue);
            final Predicate existing = query.getRestriction();
            query.where(existing == null ? partitionPredicate : criteriaBuilder.and(existing, partitionPredicate));
        };
    }

    /**
     * For use with hooks that mutate a hibernate {@link Criteria}.
     */
    public UnaryOperator<Criteria> criteriaUpdater(final Object partitionValue) {
        require(partitionValue);
        return criteria -> criteria.add(Restrictions.eq(attribute, partitionValue));
    }
}
