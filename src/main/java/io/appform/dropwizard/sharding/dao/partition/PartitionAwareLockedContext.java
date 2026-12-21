package io.appform.dropwizard.sharding.dao.partition;

import io.appform.dropwizard.sharding.dao.LockedContext;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import io.appform.dropwizard.sharding.query.QuerySpec;
import lombok.Getter;
import lombok.NonNull;
import org.hibernate.criterion.DetachedCriteria;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * A {@link LockedContext} for partitioned tables. The locked parent is read with the partition clause (done by
 * the dao that creates this context). Writes on child entities are partition restricted: the partition is
 * derived from the locked parent using the supplied extractor, e.g. {@code Company::getPartitionId}.
 * Entities that are inserted must carry a non null partition value; where a partition extractor is supplied
 * (always for createOrUpdate, optionally for save and saveAll) it must also equal the parent's partition.
 *
 * @param <T> type of the locked parent entity
 */
public class PartitionAwareLockedContext<T> {

    @Getter
    private final LockedContext<T> delegate;

    PartitionAwareLockedContext(final LockedContext<T> delegate) {
        this.delegate = delegate;
    }

    public PartitionAwareLockedContext<T> mutate(final LockedContext.Mutator<T> mutator) {
        delegate.mutate(mutator);
        return this;
    }

    public PartitionAwareLockedContext<T> apply(final Consumer<T> handler) {
        delegate.apply(handler);
        return this;
    }

    public PartitionAwareLockedContext<T> filter(final Predicate<T> predicate) {
        delegate.filter(predicate);
        return this;
    }

    public PartitionAwareLockedContext<T> filter(final Predicate<T> predicate,
                                                 final RuntimeException failureException) {
        delegate.filter(predicate, failureException);
        return this;
    }

    public T execute() {
        return delegate.execute();
    }

    /**
     * Saves the generated child. Fails if the generated child has no partition value.
     */
    /**
     * Not supported: the partition clause cannot be injected into a named query.
     * Use {@code getDelegate()} to run it unpartitioned.
     */
    @Deprecated
    public <U, Q> PartitionAwareLockedContext<T> updateUsingQuery(
            final PartitionAwareRelationalDao<U, Q> childDao,
            final io.appform.dropwizard.sharding.dao.UpdateOperationMeta updateOperationMeta) {
        throw new UnsupportedOperationException("updateUsingQuery is not supported on partition aware daos");
    }

    public <U, Q> PartitionAwareLockedContext<T> save(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final Function<T, U> entityGenerator) {
        delegate.apply(parent -> childDao.getDelegate().save(delegate,
                childDao.getPartitionSpec().requireOn(entityGenerator.apply(parent)), parent));
        return this;
    }

    /**
     * Saves the given child, after applying the handler. Fails if the entity has no partition value.
     */
    public <U, Q> PartitionAwareLockedContext<T> save(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final U entity,
            @NonNull final UnaryOperator<U> handler) {
        childDao.getPartitionSpec().requireOn(entity);
        delegate.apply(parent -> childDao.getDelegate().save(delegate, entity, handler::apply, parent));
        return this;
    }

    /**
     * Saves the generated child, which must carry the partition of its parent.
     */
    public <U, Q> PartitionAwareLockedContext<T> save(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final Function<T, U> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> childDao.getDelegate().save(delegate, childDao.getPartitionSpec()
                .requireOn(entityGenerator.apply(parent), partitionExtractor.apply(parent)), parent));
        return this;
    }

    /**
     * Saves the generated children, which must carry the partition of their parent.
     */
    public <U, Q> PartitionAwareLockedContext<T> saveAll(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final Function<T, List<U>> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> {
            final var children = entityGenerator.apply(parent);
            final var expected = partitionExtractor.apply(parent);
            children.forEach(child -> childDao.getPartitionSpec().requireOn(child, expected));
            children.forEach(child -> childDao.getDelegate().save(delegate, child, parent));
        });
        return this;
    }

    /**
     * Saves the generated children. Fails if any child has no partition value.
     */
    public <U, Q> PartitionAwareLockedContext<T> saveAll(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final Function<T, List<U>> entityGenerator) {
        delegate.apply(parent -> entityGenerator.apply(parent).forEach(entity ->
                childDao.getDelegate().save(delegate, childDao.getPartitionSpec().requireOn(entity), parent)));
        return this;
    }

    /**
     * Updates the child with the given id in the partition derived from the parent.
     */
    public <U, Q> PartitionAwareLockedContext<T> update(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final Object id,
            @NonNull final UnaryOperator<U> handler,
            @NonNull final Function<T, Q> partitionExtractor) {
        return update(childDao, childDao.idSpec(id), handler, () -> false, partitionExtractor);
    }

    public <U, Q> PartitionAwareLockedContext<T> update(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final BooleanSupplier updateNext,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> childDao.getDelegate().update(delegate,
                childDao.getPartitionSpec().apply(criteria, partitionExtractor.apply(parent)),
                updater, updateNext));
        return this;
    }

    public <U, Q> PartitionAwareLockedContext<T> update(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final QuerySpec<U, U> querySpec,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final BooleanSupplier updateNext,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> childDao.getDelegate().update(delegate,
                childDao.getPartitionSpec().apply(querySpec, partitionExtractor.apply(parent)),
                updater, updateNext));
        return this;
    }

    public <U, Q> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Supplier<U> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        return createOrUpdate(childDao, criteria, updater, p -> entityGenerator.get(), partitionExtractor);
    }

    public <U, Q> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Function<T, U> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> childDao.getDelegate().createOrUpdate(delegate,
                childDao.getPartitionSpec().apply(criteria, partitionExtractor.apply(parent)),
                updater, parent, p -> childDao.getPartitionSpec()
                        .requireOn(entityGenerator.apply(p), partitionExtractor.apply(p))));
        return this;
    }

    public <U, Q> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final QuerySpec<U, U> querySpec,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Supplier<U> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        return createOrUpdate(childDao, querySpec, updater, p -> entityGenerator.get(), partitionExtractor);
    }

    public <U, Q> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final PartitionAwareRelationalDao<U, Q> childDao,
            @NonNull final QuerySpec<U, U> querySpec,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Function<T, U> entityGenerator,
            @NonNull final Function<T, Q> partitionExtractor) {
        delegate.apply(parent -> childDao.getDelegate().createOrUpdate(delegate,
                childDao.getPartitionSpec().apply(querySpec, partitionExtractor.apply(parent)),
                updater, parent, p -> childDao.getPartitionSpec()
                        .requireOn(entityGenerator.apply(p), partitionExtractor.apply(p))));
        return this;
    }

    // Partition agnostic variants: for children that are not partitioned, or a deliberate cross-partition write.
    // No partition clause is injected and no partition value is validated.

    public <U> PartitionAwareLockedContext<T> save(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final Function<T, U> entityGenerator) {
        delegate.save(childDao, entityGenerator);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> save(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final U entity,
            @NonNull final Function<U, U> handler) {
        delegate.save(childDao, entity, handler);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> saveAll(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final Function<T, List<U>> entityGenerator) {
        delegate.saveAll(childDao, entityGenerator);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> update(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final Object id,
            @NonNull final Function<U, U> handler) {
        delegate.update(childDao, id, handler);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> update(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final BooleanSupplier updateNext) {
        delegate.update(childDao, criteria, updater, updateNext);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> update(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final QuerySpec<U, U> querySpec,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final BooleanSupplier updateNext) {
        delegate.update(childDao, querySpec, updater, updateNext);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Supplier<U> entityGenerator) {
        delegate.createOrUpdate(childDao, criteria, updater, entityGenerator);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final DetachedCriteria criteria,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Function<T, U> entityGenerator) {
        delegate.createOrUpdate(childDao, criteria, updater, entityGenerator);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> createOrUpdate(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final QuerySpec<U, U> querySpec,
            @NonNull final UnaryOperator<U> updater,
            @NonNull final Supplier<U> entityGenerator) {
        delegate.createOrUpdate(childDao, querySpec, updater, entityGenerator);
        return this;
    }

    public <U> PartitionAwareLockedContext<T> updateUsingQuery(
            @NonNull final RelationalDao<U> childDao,
            @NonNull final io.appform.dropwizard.sharding.dao.UpdateOperationMeta updateOperationMeta) {
        delegate.updateUsingQuery(childDao, updateOperationMeta);
        return this;
    }
}
