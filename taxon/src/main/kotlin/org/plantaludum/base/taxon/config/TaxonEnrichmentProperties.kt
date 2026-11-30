package org.plantaludum.base.taxon.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Anti-retry and read-path top-up settings for the vernacular refresh.
 *
 * The 7-day guard matches GBIF's own update cadence (dataset versions, weeks-to-months) while
 * costing at worst one lookup per taxon per week. The 1-hour failure TTL keeps a GBIF outage from
 * hiding a taxon's name for a week.
 */
@ConfigurationProperties(prefix = "taxon.enrichment")
class TaxonEnrichmentProperties(
  val vernacular: VernacularProperties = VernacularProperties(),
) {
  class VernacularProperties(
    val guardTtl: Duration = Duration.ofDays(7),
    val failedRetryTtl: Duration = Duration.ofHours(1),
    /** Bounded fire-and-forget top-up on the read path; failures never affect the response. */
    val topUpEnabled: Boolean = true,
    /** At most this many taxa are refreshed per read request. */
    val topUpMaxTaxa: Int = 3,
  )
}
