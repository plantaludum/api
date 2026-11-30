package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Anti-retry settings for the media refresh. Defaults: 30 days after any non-failure outcome
 * (GBIF media rarely change and the mobile caches for 30 days too), one hour after a failure
 * (a GBIF outage must not lock a taxon out for a month).
 */
@ConfigurationProperties(prefix = "observation.enrichment")
class ObservationEnrichmentProperties(
  val media: MediaProperties = MediaProperties(),
) {
  class MediaProperties(
    val guardTtl: Duration = Duration.ofDays(30),
    val failedRetryTtl: Duration = Duration.ofHours(1),
    /**
     * Cache ceiling per taxon. A refresh fetches a full GBIF page (needed to re-parse cached
     * licences) but only adds observations up to this many: previews need one image, and unbounded
     * growth would make every `search` load hundreds of observations per taxon.
     */
    val maxObservationsPerTaxon: Int = 10,
  )
}
