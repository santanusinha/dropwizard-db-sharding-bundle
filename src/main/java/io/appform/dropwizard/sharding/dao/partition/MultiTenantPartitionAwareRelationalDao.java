package io.appform.dropwizard.sharding.dao.partition;

import io.appform.dropwizard.sharding.dao.MultiTenantRelationalDao;
import io.appform.dropwizard.sharding.dao.RelationalDao;
import lombok.NonNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi tenant flavour of {@link PartitionAwareRelationalDao}. All partition behaviour lives in the tenant
 * bound {@link PartitionAwareRelationalDao} returned by {@link #forTenant(String)}.
 *
 * @param <T> entity type
 * @param <P> partition value type
 */
public class MultiTenantPartitionAwareRelationalDao<T, P> {

    private final MultiTenantRelationalDao<T> delegate;
    private final PartitionSpec<T> partitionSpec;
    private final Map<String, PartitionAwareRelationalDao<T, P>> tenantDaos = new ConcurrentHashMap<>();

    public MultiTenantPartitionAwareRelationalDao(@NonNull final MultiTenantRelationalDao<T> delegate,
                                                  @NonNull final Class<T> entityClass) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass);
    }

    public MultiTenantPartitionAwareRelationalDao(@NonNull final MultiTenantRelationalDao<T> delegate,
                                                  @NonNull final Class<T> entityClass,
                                                  @NonNull final String partitionAttribute) {
        this.delegate = delegate;
        this.partitionSpec = PartitionSpec.of(entityClass, partitionAttribute);
    }

    public PartitionAwareRelationalDao<T, P> forTenant(@NonNull final String tenantId) {
        return tenantDaos.computeIfAbsent(tenantId, id -> new PartitionAwareRelationalDao<>(
                new RelationalDao<>(id, delegate), partitionSpec));
    }
}
