package io.appform.dropwizard.sharding;

import com.codahale.metrics.health.HealthCheckRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Maps;
import io.appform.dropwizard.sharding.config.ShardedHibernateFactory;
import io.appform.dropwizard.sharding.config.ShardingBundleOptions;
import io.dropwizard.Configuration;
import io.dropwizard.db.DataSourceFactory;
import io.dropwizard.jersey.DropwizardResourceConfig;
import io.dropwizard.jersey.setup.JerseyEnvironment;
import io.dropwizard.lifecycle.setup.LifecycleEnvironment;
import io.dropwizard.setup.AdminEnvironment;
import io.dropwizard.setup.Bootstrap;
import io.dropwizard.setup.Environment;
import lombok.Getter;
import org.junit.jupiter.api.BeforeEach;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 *
 */
public abstract class BundleBasedTestBase {
    protected static class TestConfig extends Configuration {
        @Getter
        private ShardedHibernateFactory shards = ShardedHibernateFactory.builder()
                .shardingOptions(ShardingBundleOptions.builder()
                        .build())
                .build();

    }

    protected final TestConfig testConfig = new TestConfig();
    protected final HealthCheckRegistry healthChecks = mock(HealthCheckRegistry.class);
    protected final JerseyEnvironment jerseyEnvironment = mock(JerseyEnvironment.class);
    protected final LifecycleEnvironment lifecycleEnvironment = mock(LifecycleEnvironment.class);
    protected final Environment environment = mock(Environment.class);
    protected final AdminEnvironment adminEnvironment = mock(AdminEnvironment.class);
    protected final Bootstrap<?> bootstrap = mock(Bootstrap.class);


    protected abstract DBShardingBundleBase<TestConfig> getBundle();

    private DataSourceFactory createConfig(String dbName) {
        Map<String, String> properties = Maps.newHashMap();
        properties.put("hibernate.dialect", io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.dialect());
        properties.put("hibernate.hbm2ddl.auto", "create");
        properties.putAll(io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.hibernateProperties());

        DataSourceFactory shard = new DataSourceFactory();
        shard.setDriverClass(io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.driverClass());
        shard.setUrl(io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.url(dbName));
        shard.setValidationQuery("select 1");
        io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.applyCredentials(shard);
        io.appform.dropwizard.sharding.testsupport.TestDatabaseConfig.applyPoolLimits(shard);
        shard.setProperties(properties);

        return shard;
    }

    @BeforeEach
    public void setup() {
        testConfig.shards.setShards(ImmutableList.of(createConfig("1"), createConfig("2")));
        when(jerseyEnvironment.getResourceConfig()).thenReturn(new DropwizardResourceConfig());
        when(environment.jersey()).thenReturn(jerseyEnvironment);
        when(environment.lifecycle()).thenReturn(lifecycleEnvironment);
        when(environment.healthChecks()).thenReturn(healthChecks);
        when(environment.admin()).thenReturn(adminEnvironment);
        when(bootstrap.getHealthCheckRegistry()).thenReturn(mock(HealthCheckRegistry.class));
        when(bootstrap.getObjectMapper()).thenReturn(mock(ObjectMapper.class));
    }
}
