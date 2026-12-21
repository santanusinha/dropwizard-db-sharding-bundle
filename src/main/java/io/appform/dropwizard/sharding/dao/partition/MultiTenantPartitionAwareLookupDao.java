package io.appform.dropwizard.sharding.dao.partition;

import io.appform.dropwizard.sharding.dao.LookupDao;
import io.appform.dropwizard.sharding.dao.MultiTenantLookupDao;
import lombok.NonNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi tenant flavour of {@link PartitionAwareLookupDao}. All partition behaviour lives in the tenant bound
 * {@link PartitionAwareLookupDao} returned by {@link #forTenant(String)}, so both flavours stay identical.
 * Cacheable multi tenant daos can be wrapped too; partition aware reads always go to the database because
 * the cache is not keyed by partition.
 *
 * @param <T> entity type
 * @param <P> partition value type
 */
public class MultiTenantPartitionAwareLookupDao<T, P> {

    private final MultiTenantLookupDao<T> delegate;
    private final PartitionSpec<T> partitionSpec;
    private final Map<String, PartitionAwareLookupDao<T, P>> tenantDaos = new ConcurrentHashMap<>();

    public MultiTenantPartitionAwareLookupDao(@NonNull final MultiTenantLookupDao<T> delegate,
                                              @NonNull final Class<T> entityClass) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass);
    }

    public MultiTenantPartitionAwareLookupDao(@NonNull final MultiTenantLookupDao<T> delegate,
                                              @NonNull final Class<T> entityClass,
                                              @NonNull final String partitionAttribute) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass, partitionAttribute);
    }

    public PartitionAwareLookupDao<T, P> forTenant(@NonNull final String tenantId) {
        return tenantDaos.computeIfAbsent(tenantId, id -> new PartitionAwareLookupDao<>(
                new LookupDao<>(id, delegate), partitionSpec));
    }
}
