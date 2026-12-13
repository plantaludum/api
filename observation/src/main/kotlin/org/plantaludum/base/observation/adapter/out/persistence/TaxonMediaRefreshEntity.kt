package org.plantaludum.base.observation.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

/**
 * One row per taxon whose media cache has been refreshed at least once. Deliberately no FK to
 * `taxon`: it is operational state about the observation cache, not a domain relation.
 */
@Table("taxon_media_refresh")
internal data class TaxonMediaRefreshEntity(
    @Id val taxonId: String,
    val lastAttemptAt: Instant,
    val lastOutcome: String,
    val lastObservationsAdded: Int,
    val lastMediaRefreshed: Int,
)
