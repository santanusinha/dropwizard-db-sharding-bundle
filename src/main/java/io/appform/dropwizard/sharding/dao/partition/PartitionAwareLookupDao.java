package io.appform.dropwizard.sharding.dao.partition;

import io.appform.dropwizard.sharding.dao.LookupDao;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.query.QuerySpec;
import io.appform.dropwizard.sharding.scroll.ScrollPointer;
import io.appform.dropwizard.sharding.scroll.ScrollResult;
import lombok.Getter;
import lombok.NonNull;
import org.hibernate.Criteria;
import org.hibernate.criterion.DetachedCriteria;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * A {@link LookupDao} companion for tables partitioned on an entity attribute (see
 * {@link PartitionColumn}). Every read adds {@code partition = ?} to the query. A null partition value
 * is rejected. The wrapped dao is untouched and can keep being used for non partitioned access.
 *
 * @param <T> entity type
 * @param <P> partition value type
 */
public class PartitionAwareLookupDao<T, P> {

    @Getter
    private final LookupDao<T> delegate;
    @Getter
    private final PartitionSpec<T> partitionSpec;

    PartitionAwareLookupDao(final LookupDao<T> delegate, final PartitionSpec<T> partitionSpec) {
        this.delegate = delegate;
        this.partitionSpec = partitionSpec;
    }

    /**
     * Partition attribute is the one annotated with {@link PartitionColumn}.
     */
    public PartitionAwareLookupDao(final LookupDao<T> delegate, final Class<T> entityClass) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass);
    }

    public PartitionAwareLookupDao(final LookupDao<T> delegate,
                                   final Class<T> entityClass,
                                   final String partitionAttribute) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass, partitionAttribute);
    }

    public Optional<T> get(final String key, final P partition) throws Exception {
        return delegate.get(key, partitionSpec.criteriaUpdater(partition));
    }

    public <U> U get(final String key, final P partition, final Function<T, U> handler) throws Exception {
        return delegate.get(key, partitionSpec.criteriaUpdater(partition), handler);
    }

    /**
     * {@code criteriaUpdater} runs first, then the partition restriction is added.
     */
    public Optional<T> get(final String key,
                           final P partition,
                           final UnaryOperator<Criteria> criteriaUpdater) throws Exception {
        return delegate.get(key, partitionCriteria(partition, criteriaUpdater));
    }

    public <U> U get(final String key,
                     final P partition,
                     final UnaryOperator<Criteria> criteriaUpdater,
                     final Function<T, U> handler) throws Exception {
        return delegate.get(key, partitionCriteria(partition, criteriaUpdater), handler);
    }

    public List<T> get(final List<String> keys, final P partition) {
        partitionSpec.require(partition);
        return delegate.get(keys, criteria -> partitionSpec.apply(criteria, partition));
    }

    private UnaryOperator<Criteria> partitionCriteria(final P partition,
                                                      final UnaryOperator<Criteria> criteriaUpdater) {
        final var partitionUpdater = partitionSpec.criteriaUpdater(partition);
        return criteria -> partitionUpdater.apply(criteriaUpdater.apply(criteria));
    }

    public List<T> scatterGather(final P partition, final QuerySpec<T, T> querySpec) {
        return delegate.scatterGather(partitionSpec.apply(querySpec, partition));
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
    public Map<Integer, List<T>> run(final P partition, final DetachedCriteria criteria) {
        return delegate.run(partitionSpec.apply(criteria, partition));
    }

    @SuppressWarnings("rawtypes")
    public <U> U run(final P partition,
                     final DetachedCriteria criteria,
                     final Function<Map<Integer, List<T>>, U> translator) {
        return delegate.run(partitionSpec.apply(criteria, partition), translator);
    }

    public boolean exists(final String key, final P partition) throws Exception {
        return get(key, partition).isPresent();
    }

    public List<T> scatterGather(final P partition, final DetachedCriteria criteria) {
        return delegate.scatterGather(partitionSpec.apply(criteria, partition));
    }

    public List<T> scatterGather(final P partition,
                                 final QuerySpec<T, T> querySpec,
                                 final int start,
                                 final int numRows) {
        return delegate.scatterGather(partitionSpec.apply(querySpec, partition), start, numRows);
    }

    public List<Long> count(final P partition, final DetachedCriteria criteria) {
        return delegate.count(partitionSpec.apply(criteria, partition));
    }

    /**
     * Saves the entity. Fails if the entity has no partition value.
     */
    public Optional<T> save(final T entity) throws Exception {
        return delegate.save(partitionSpec.requireOn(entity));
    }

    public <U> U save(final T entity, final Function<T, U> handler) throws Exception {
        return delegate.save(partitionSpec.requireOn(entity), handler);
    }

    /**
     * Updates the entity with the key in the partition or creates it. The created entity must carry a
     * partition value.
     */
    public Optional<T> createOrUpdate(final String id,
                                      final P partition,
                                      final UnaryOperator<T> updater,
                                      final Supplier<T> entityGenerator) {
        return delegate.createOrUpdate(id, partitionSpec.criteriaUpdater(partition), updater,
                () -> partitionSpec.requireOn(entityGenerator.get()));
    }

    public boolean update(final String id, final P partition, final Function<Optional<T>, T> updater) {
        return delegate.update(id, partitionSpec.criteriaUpdater(partition), updater);
    }

    public boolean updateInLock(final String id, final P partition, final Function<Optional<T>, T> updater) {
        return delegate.updateInLock(id, partitionSpec.criteriaUpdater(partition), updater);
    }

    public boolean delete(final String id, final P partition) {
        return delegate.delete(id, partitionSpec.criteriaUpdater(partition));
    }

    public PartitionAwareLockedContext<T> lockAndGetExecutor(final String id, final P partition) {
        return new PartitionAwareLockedContext<>(
                delegate.lockAndGetExecutor(id, partitionSpec.criteriaUpdater(partition)));
    }

    /**
     * Saves the entity and returns a context to continue with. Fails if the entity has no partition value.
     */
    public PartitionAwareLockedContext<T> saveAndGetExecutor(final T entity) {
        return new PartitionAwareLockedContext<>(delegate.saveAndGetExecutor(partitionSpec.requireOn(entity)));
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String id, final P partition) {
        return readOnlyExecutor(id, partition, () -> false);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String id,
                                               final P partition,
                                               final Supplier<Boolean> entityPopulator) {
        return new ReadOnlyContext<>(
                delegate.readOnlyExecutor(id, partitionSpec.criteriaUpdater(partition), entityPopulator));
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String id,
                                               final P partition,
                                               final UnaryOperator<Criteria> criteriaUpdater) {
        return readOnlyExecutor(id, partition, criteriaUpdater, () -> false);
    }

    public ReadOnlyContext<T> readOnlyExecutor(final String id,
                                               final P partition,
                                               final UnaryOperator<Criteria> criteriaUpdater,
                                               final Supplier<Boolean> entityPopulator) {
        return new ReadOnlyContext<>(
                delegate.readOnlyExecutor(id, partitionCriteria(partition, criteriaUpdater), entityPopulator));
    }

    /**
     * Not supported: the partition clause cannot be injected into a named query.
     * Use {@code getDelegate()} to run it unpartitioned.
     */
    @Deprecated
    public int updateUsingQuery(final String id, final P partition,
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

    /**
     * Not supported: the partition clause cannot be injected into a raw session.
     * Use {@code getDelegate()} to run it unpartitioned.
     */
    @Deprecated
    public <U, V> V runInSession(final java.util.function.BiFunction<Integer, org.hibernate.Session, U> sessionHandler,
                              final Function<Map<Integer, U>, V> translator) {
        throw new UnsupportedOperationException("runInSession is not supported on partition aware daos");
    }

    /**
     * Opt-in for when the partition is not known upfront: the entity read is NOT partition restricted, but
     * children read through {@code readAugmentParent} still are, using the partition found on the entity.
     */
    public ReadOnlyContext<T> readOnlyExecutorAcrossPartitions(final String id) {
        return new ReadOnlyContext<>(delegate.readOnlyExecutor(id));
    }

    /**
     * Read only context whose entity read is already partition restricted and which can augment the
     * entity with partition restricted children.
     */
    public static class ReadOnlyContext<T> {

        @Getter
        private final LookupDao.ReadOnlyContext<T> delegate;

        ReadOnlyContext(final LookupDao.ReadOnlyContext<T> delegate) {
            this.delegate = delegate;
        }

        public ReadOnlyContext<T> apply(final Consumer<T> handler) {
            delegate.apply(handler);
            return this;
        }

        /**
         * Reads children of the entity and hands them to {@code consumer}. The partition of the child
         * query is {@code partitionExtractor.apply(entity)}, e.g. {@code Company::getPartitionId}.
         *
         * @param childDao           partition aware dao of the child
         * @param queryFilterSpec    association mapping, criteria or query spec selecting the children
         * @param partitionExtractor derives the child partition from the entity; must not return null
         */
        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final RelationalDao.QueryFilterSpec<U> queryFilterSpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return apply(parent -> {
                final var query = ChildQueries.build(parent, queryFilterSpec, childDao.getPartitionSpec(),
                        partitionExtractor.apply(parent));
                final var children = query.getCriteria() != null
                        ? childDao.getDelegate().select(delegate, query.getCriteria(), first, numResults)
                        : childDao.getDelegate().select(delegate, query.getQuerySpec(), first, numResults);
                consumer.accept(parent, children);
            });
        }

        /**
         * Same as {@link #readAugmentParent} but fetches at most one child.
         */
        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final RelationalDao.QueryFilterSpec<U> queryFilterSpec,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, queryFilterSpec, 0, 1, consumer, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final DetachedCriteria criteria,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, criteria, 0, 1, consumer, p -> true, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final DetachedCriteria criteria,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, criteria, 0, 1, consumer, filter, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final DetachedCriteria criteria,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, criteria, first, numResults, consumer, p -> true, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final DetachedCriteria criteria,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return apply(parent -> {
                if (filter.test(parent)) {
                    consumer.accept(parent, childDao.getDelegate().select(delegate,
                            childDao.getPartitionSpec().apply(criteria, partitionExtractor.apply(parent)),
                            first, numResults));
                }
            });
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, p -> querySpec, 0, 1, consumer, p -> true, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, p -> querySpec, 0, 1, consumer, filter, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, p -> querySpec, first, numResults, consumer, p -> true,
                    partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, p -> querySpec, first, numResults, consumer, filter,
                    partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, querySpecFactory, 0, 1, consumer, p -> true, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, querySpecFactory, 0, 1, consumer, filter, partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Function<T, Q> partitionExtractor) {
            return readAugmentParent(childDao, querySpecFactory, first, numResults, consumer, p -> true,
                    partitionExtractor);
        }

        public <U, Q> ReadOnlyContext<T> readAugmentParent(
                @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter,
                @NonNull final Function<T, Q> partitionExtractor) {
            return apply(parent -> {
                if (filter.test(parent)) {
                    consumer.accept(parent, childDao.getDelegate().select(delegate,
                            childDao.getPartitionSpec().apply(querySpecFactory.apply(parent),
                                    partitionExtractor.apply(parent)),
                            first, numResults));
                }
            });
        }

        // Partition agnostic variants: for children that are not partitioned, or a deliberate cross-partition read.

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final DetachedCriteria criteria,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readAugmentParent(childDao, criteria, first, numResults, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final DetachedCriteria criteria,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readAugmentParent(childDao, criteria, first, numResults, consumer, filter);
            return this;
        }

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readAugmentParent(childDao, querySpec, first, numResults, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readAugmentParent(childDao, querySpec, first, numResults, consumer, filter);
            return this;
        }

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readAugmentParent(childDao, querySpecFactory, first, numResults, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                final int first,
                final int numResults,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readAugmentParent(childDao, querySpecFactory, first, numResults, consumer, filter);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final DetachedCriteria criteria,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readOneAugmentParent(childDao, criteria, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final DetachedCriteria criteria,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readOneAugmentParent(childDao, criteria, consumer, filter);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readOneAugmentParent(childDao, querySpec, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final QuerySpec<U, U> querySpec,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readOneAugmentParent(childDao, querySpec, consumer, filter);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                @NonNull final BiConsumer<T, List<U>> consumer) {
            delegate.readOneAugmentParent(childDao, querySpecFactory, consumer);
            return this;
        }

        public <U> ReadOnlyContext<T> readOneAugmentParent(
                @NonNull final RelationalDao<U> childDao,
                @NonNull final Function<T, QuerySpec<U, U>> querySpecFactory,
                @NonNull final BiConsumer<T, List<U>> consumer,
                @NonNull final Predicate<T> filter) {
            delegate.readOneAugmentParent(childDao, querySpecFactory, consumer, filter);
            return this;
        }

        public Optional<T> execute() {
            return delegate.execute();
        }
    }
}
