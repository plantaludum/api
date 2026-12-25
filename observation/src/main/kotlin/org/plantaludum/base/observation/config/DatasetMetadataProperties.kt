package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * The `gbif-dataset-metadata` job. A dataset stored between two passes waits at most [period] for
 * its first reading, and the mark of the datasets that have a displayable photo is at most
 * [period] late.
 */
@ConfigurationProperties("observation.dataset-metadata")
internal class DatasetMetadataProperties(
    val enabled: Boolean = false,
    val period: Duration = Duration.ofMinutes(30),
    /** Datasets read from GBIF in one pass. */
    val batchSize: Int = 50,
    val refreshPeriod: Duration = Duration.ofDays(30),
    val retryDelay: Duration = Duration.ofHours(1),
) {
    init {
        require(!period.isNegative && !period.isZero) { "period must be strictly positive" }
        require(batchSize > 0) { "batch-size must be strictly positive" }
        require(!refreshPeriod.isNegative && !refreshPeriod.isZero) { "refresh-period must be strictly positive" }
        require(!retryDelay.isNegative && !retryDelay.isZero) { "retry-delay must be strictly positive" }
    }
}
