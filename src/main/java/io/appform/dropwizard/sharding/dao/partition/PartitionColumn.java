package io.appform.dropwizard.sharding.dao.partition;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the entity attribute that holds the table partition key (for example a week-of-year based
 * {@code partition_id}). Partition aware DAOs add an equality predicate on this attribute to every
 * read query so that the database can prune partitions.
 * <p>
 * Exactly one attribute per entity may carry this annotation.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface PartitionColumn {
}
