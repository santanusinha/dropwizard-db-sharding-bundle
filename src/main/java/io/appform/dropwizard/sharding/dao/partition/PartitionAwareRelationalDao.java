package io.appform.dropwizard.sharding.dao.partition;

import com.google.common.base.Preconditions;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.query.QuerySpec;
import lombok.Getter;
import lombok.NonNull;
import org.apache.commons.lang3.reflect.FieldUtils;
import io.appform.dropwizard.sharding.scroll.ScrollPointer;
import io.appform.dropwizard.sharding.scroll.ScrollResult;
import org.hibernate.Criteria;
import org.hibernate.criterion.DetachedCriteria;
import org.hibernate.criterion.Restrictions;

import javax.persistence.Id;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * A {@link RelationalDao} companion for tables partitioned on an entity attribute (see
 * {@link PartitionColumn}). Every read adds {@code partition = ?} to the query. The partition value is
 * either passed explicitly or, inside a {@link ReadOnlyContext}, derived from the parent entity.
 * A null partition value is rejected. The wrapped dao is untouched and can keep being used for
 * non partitioned access.
 *
 * @param <T> entity type
 * @param <P> partition value type
 */
public class PartitionAwareRelationalDao<T, P> {

    @Getter
    private final RelationalDao<T> delegate;
    @Getter
    private final PartitionSpec<T> partitionSpec;
    private final String keyAttribute;

    /**
     * Partition attribute is the one annotated with {@link PartitionColumn}.
     */
    public PartitionAwareRelationalDao(final RelationalDao<T> delegate, final Class<T> entityClass) {
        this(delegate, PartitionSpec.of(entityClass));
    }

    public PartitionAwareRelationalDao(final RelationalDao<T> delegate,
                                       final Class<T> entityClass,
                                       final String partitionAttribute) {
        this(delegate, PartitionSpec.of(entityClass, partitionAttribute));
    }

    PartitionAwareRelationalDao(final RelationalDao<T> delegate, final PartitionSpec<T> partitionSpec) {
        this.delegate = delegate;
        this.partitionSpec = partitionSpec;
        final var idFields = FieldUtils.getFieldsWithAnnotation(partitionSpec.getEntityClass(), Id.class);
        Preconditions.checkArgument(idFields.length == 1, "Exactly one field needs to be designated as @Id");
        this.keyAttribute = idFields[0].getName();
    }

    public Optional<T> get(final String parentKey, final P partition, final Object key) throws Exception {
        return select(parentKey, partition, (root, query, cb) -> query.where(cb.equal(root.get(keyAttribute), key)),
                0, 1).stream().findFirst();
    }

    public boolean exists(final String parentKey, final P partition, final Object key) throws Exception {
        return get(parentKey, partition, key).isPresent();
    }

    public List<T> select(final String parentKey,
                          final P partition,
                          final DetachedCriteria criteria,
                          final int start,
                          final int numResults) throws Exception {
        return delegate.select(parentKey, partitionSpec.apply(criteria, partition), start, numResults);
    }

    public List<T> select(final String parentKey,
                          final P partition,
                          final QuerySpec<T, T> querySpec,
                          final int start,
                          final int numResults) throws Exception {
        return delegate.select(parentKey, partitionSpec.apply(querySpec, partition), start, numResults);
    }

    public long count(final String parentKey, final P partition, final DetachedCriteria criteria) {
        return delegate.count(parentKey, partitionSpec.apply(criteria, partition));
    }

    public long count(final String parentKey, final P partition, final QuerySpec<T, Long> querySpec) {
        return delegate.count(parentKey, partitionSpec.apply(querySpec, partition));
    }

    public <U> U get(final String parentKey,
                     final P partition,
                     final Object key,
                     final Function<T, U> function) throws Exception {
        // handler runs inside the transaction so lazy loading works, same as RelationalDao.get
        return select(parentKey, partition, idSpec(key), 0, 1,
                result -> function.apply(result.stream().findFirst().orElse(null)));
    }

    public <U> U select(final String parentKey,
                        final P partition,
                        final DetachedCriteria criteria,
                        final int start,
                        final int numResults,
                        final Function<List<T>, U> handler) throws Exception {
        return delegate.select(parentKey, partitionSpec.apply(criteria, partition), start, numResults, handler);
    }

    public <U> U select(final String parentKey,
                        final P partition,
                        final QuerySpec<T, T> querySpec,
                        final int start,
                        final int numResults,
                        final Function<List<T>, U> handler) throws Exception {
        return delegate.select(parentKey, partitionSpec.apply(querySpec, partition), start, numResults, handler);
    }

    public List<Long> countScatterGather(final P partition, final DetachedCriteria criteria) {
        return delegate.countScatterGather(partitionSpec.apply(criteria, partition));
    }

    public List<T> scatterGather(final P partition,
                                 final DetachedCriteria criteria,
                                 final int start,
                                 final int numRows) {
        return delegate.scatterGather(partitionSpec.apply(criteria, partition), start, numRows);
    }

    public List<T> scatterGather(final P partition,
                                 final QuerySpec<T, T> querySpec,
                                 final int start,
                                 final int numRows) {
        return delegate.scatterGather(partitionSpec.apply(querySpec, partition), start, numRows);
    }

    public ScrollResult<T> scrollDown(final P partition,
                                      final DetachedCriteria criteria,
                                      final ScrollPointer pointer,
                                      final int pageSize,
                                      final String sortFieldName) {
        return delegate.scrollDown(partitionSpec.apply(criteria, partition), pointer, pageSize, sortFieldName);
    }

    public ScrollResult<T> scrollUp(final P partition,
                                    final DetachedCriteria criteria,
                                    final ScrollPointer pointer,
                                    final int pageSize,
                                    final String sortFieldName) {
        return delegate.scrollUp(partitionSpec.apply(criteria, partition), pointer, pageSize, sortFieldName);
    }

    public ScrollResult<T> scrollDown(final P partition,
                                      final QuerySpec<T, T> querySpec,
                                      final ScrollPointer pointer,
                                      final int pageSize,
                                      final String sortFieldName) {
        return delegate.scrollDown(partitionSpec.apply(querySpec, partition), pointer, pageSize, sortFieldName);
    }

    public ScrollResult<T> scrollUp(final P partition,
                                    final QuerySpec<T, T> querySpec,
                                    final ScrollPointer pointer,
                                    final int pageSize,
                                    final String sortFieldName) {
        return delegate.scrollUp(partitionSpec.apply(querySpec, partition), pointer, pageSize, sortFieldName);
    }

    @SuppressWarnings("rawtypes")
    public Map<Integer, List> run(final P partition, final DetachedCriteria criteria) {
        return delegate.run(partitionSpec.apply(criteria, partition));
    }

    @SuppressWarnings("rawtypes")
    public <U> U run(final P partition,
                     final DetachedCriteria criteria,
                     final Function<Map<Integer, List>, U> translator) {
        return delegate.run(partitionSpec.apply(criteria, partition), translator);
    }

    public boolean update(final String parentKey,
                          final P partition,
                          final QuerySpec<T, T> querySpec,
                          final Function<T, T> updater) {
        return delegate.update(parentKey, partitionSpec.apply(querySpec, partition), updater);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey, final P partition, final Object key) {
        return readOnlyExecutor(parentKey, partition, key, UnaryOperator.identity(), () -> false);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final Object key,
                                               final UnaryOperator<Criteria> criteriaUpdater) {
        return readOnlyExecutor(parentKey, partition, key, criteriaUpdater, () -> false);
    }

    /**
     * {@code criteriaUpdater} runs first, then the partition restriction is added.
     */
    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final Object key,
                                               final UnaryOperator<Criteria> criteriaUpdater,
                                               final Supplier<Boolean> entityPopulator) {
        final var partitionUpdater = partitionSpec.criteriaUpdater(partition);
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(parentKey, key,
                criteria -> partitionUpdater.apply(criteriaUpdater.apply(criteria)), entityPopulator));
    }

    /**
     * Not supported: the partition clause cannot be injected into a named query.
     * Use {@code getDelegate()} to run it unpartitioned.
     */
    @Deprecated
    public int updateUsingQuery(final String parentKey, final P partition,
                                final io.appform.dropwizard.sharding.dao.UpdateOperationMeta updateOperationMeta) {
        throw new UnsupportedOperationException("updateUsingQuery is not supported on partition aware daos");
    }

    /**
     * Not supported: the partition clause cannot be injected into a raw session.
     * Use {@code getDelegate()} to run it unpartitioned.
     */
    @Deprecated
    public <U> U runInSession(final String id, final P partition, final Function<org.hibernate.Session, U> handler) {
        throw new UnsupportedOperationException("runInSession is not supported on partition aware daos");
    }

    QuerySpec<T, T> idSpec(final Object id) {
        return (root, query, cb) -> query.where(cb.equal(root.get(keyAttribute), id));
    }

    /**
     * Saves the entity. Fails if the entity has no partition value.
     */
    public Optional<T> save(final String parentKey, final T entity) throws Exception {
        return delegate.save(parentKey, partitionSpec.requireOn(entity));
    }

    public <U> U save(final String parentKey, final T entity, final Function<T, U> handler) {
        return delegate.save(parentKey, partitionSpec.requireOn(entity), handler);
    }

    /**
     * Saves all entities. Fails if any entity has no partition value; nothing is saved in that case.
     */
    public boolean saveAll(final String parentKey, final Collection<T> entities) {
        entities.forEach(partitionSpec::requireOn);
        return delegate.saveAll(parentKey, entities);
    }

    public boolean update(final String parentKey,
                          final P partition,
                          final Object id,
                          final Function<T, T> updater) {
        return update(parentKey, partition, DetachedCriteria.forClass(partitionSpec.getEntityClass())
                .add(Restrictions.eq(keyAttribute, id)), updater);
    }

    public boolean update(final String parentKey,
                          final P partition,
                          final DetachedCriteria criteria,
                          final Function<T, T> updater) {
        return delegate.update(parentKey, partitionSpec.apply(criteria, partition), updater);
    }

    public boolean updateAll(final String parentKey,
                             final P partition,
                             final int start,
                             final int numRows,
                             final DetachedCriteria criteria,
                             final Function<T, T> updater) {
        return delegate.updateAll(parentKey, start, numRows, partitionSpec.apply(criteria, partition), updater);
    }

    public boolean updateAll(final String parentKey,
                             final P partition,
                             final int start,
                             final int numRows,
                             final QuerySpec<T, T> querySpec,
                             final Function<T, T> updater) {
        return delegate.updateAll(parentKey, start, numRows, partitionSpec.apply(querySpec, partition), updater);
    }

    /**
     * Updates the entity matching the criteria in the partition or creates it. The created entity must carry a
     * partition value.
     */
    public Optional<T> createOrUpdate(final String parentKey,
                                      final P partition,
                                      final DetachedCriteria criteria,
                                      final UnaryOperator<T> updater,
                                      final Supplier<T> entityGenerator) {
        return delegate.createOrUpdate(parentKey, partitionSpec.apply(criteria, partition), updater,
                () -> partitionSpec.requireOn(entityGenerator.get()));
    }

    public PartitionAwareLockedContext<T> lockAndGetExecutor(final String parentKey,
                                                             final P partition,
                                                             final DetachedCriteria criteria) {
        return new PartitionAwareLockedContext<>(
                delegate.lockAndGetExecutor(parentKey, partitionSpec.apply(criteria, partition)));
    }

    public PartitionAwareLockedContext<T> lockAndGetExecutor(final String parentKey,
                                                             final P partition,
                                                             final QuerySpec<T, T> querySpec) {
        return new PartitionAwareLockedContext<>(
                delegate.lockAndGetExecutor(parentKey, partitionSpec.apply(querySpec, partition)));
    }

    /**
     * Saves the entity and returns a context to continue with. Fails if the entity has no partition value.
     */
    public PartitionAwareLockedContext<T> saveAndGetExecutor(final String parentKey, final T entity) {
        return new PartitionAwareLockedContext<>(
                delegate.saveAndGetExecutor(parentKey, partitionSpec.requireOn(entity)));
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final DetachedCriteria criteria,
                                               final int first,
                                               final int numResults) {
        return readOnlyExecutor(parentKey, partition, criteria, first, numResults, () -> false);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final DetachedCriteria criteria,
                                               final int first,
                                               final int numResults,
                                               final Supplier<Boolean> entityPopulator) {
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(parentKey,
                partitionSpec.apply(criteria, partition), first, numResults, entityPopulator));
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final QuerySpec<T, T> querySpec,
                                               final int first,
                                               final int numResults) {
        return readOnlyExecutor(parentKey, partition, querySpec, first, numResults, () -> false);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String parentKey,
                                               final P partition,
                                               final QuerySpec<T, T> querySpec,
                                               final int first,
                                               final int numResults,
                                               final Supplier<Boolean> entityPopulator) {
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(parentKey,
                partitionSpec.apply(querySpec, partition), first, numResults, entityPopulator));
    }

    /**
     * Opt-in for when the partition of the parent is not known upfront: the parent query is NOT partition
     * restricted, but children read through {@code readAugmentParent} still are, using the partition found on
     * each parent.
     */
    public ReadOnlyContext<T> readOnlyExecutorAcrossPartitions(final String parentKey,
                                                               final DetachedCriteria criteria,
                                                               final int first,
                                                               final int numResults) {
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(parentKey, criteria, first, numResults));
    }

    public ReadOnlyContext<T> readOnlyExecutorAcrossPartitions(final String parentKey,
                                                               final QuerySpec<T, T> querySpec,
                                                               final int first,
                                                               final int numResults) {
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(parentKey, querySpec, first, numResults));
    }

    /**
     * Read only context whose parent query is already partition restricted and which can augment the
     * parent with partition restricted children.
     */
    public static class ReadOnlyContext<T> {

        @Getter
        private final RelationalDao.ReadOnlyContext<T> delegate;

        ReadOnlyContext(final RelationalDao.ReadOnlyContext<T> delegate) {
            this.delegate = delegate;
        }

        public ReadOnlyContext<T> apply(final Consumer<List<T>> handler) {
            delegate.apply(handler);
            return this;
        }

        /**
         * Reads children for every parent and hands them to {@code consumer}. The partition of the child
         * query is {@code partitionExtractor.apply(parent)}, e.g. {@code Company::getPartitionId}.
         *
         * @param childDao           partition aware dao of the child
         * @param queryFilterSpec    association mapping, criteria or query spec selecting the children
         * @param partitionExtractor derives the child partition from the parent; must not return null
         */
        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final RelationalDao.QueryFilterSpec<U> queryFilterSpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return apply(parents -> parents.forEach(parent -> {
                final var query = ChildQueries.build(parent, queryFilterSpec, childDao.getPartitionSpec(),
                        partitionExtractor.apply(parent));
                final var children = query.getCriteria() != null
                        ? childDao.getDelegate().select(delegate, query.getCriteria(), first, numResults)
                        : childDao.getDelegate().select(delegate, query.getQuerySpec(), first, numResults);
                consumer.accept(parent, children);
            }));
        }

        /**
         * Partition agnostic variant, for children that are not partitioned or a deliberate cross-partition read.
         */
        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final RelationalDao.QueryFilterSpec<U> queryFilterSpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readAugmentParent(childDao, queryFilterSpec, first, numResults, consumer);
            return this;
        }

        public Optional<List<T>> execute() {
            return delegate.execute();
        }
    }
}
