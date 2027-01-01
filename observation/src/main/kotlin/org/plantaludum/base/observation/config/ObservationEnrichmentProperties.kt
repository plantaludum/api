package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Anti-retry settings for the media refresh. Defaults: 30 days after any non-failure outcome
 * (GBIF media rarely change), one hour after a failure
 * (a GBIF outage must not lock a taxon out for a month).
 */
@ConfigurationProperties(prefix = "observation.enrichment")
class ObservationEnrichmentProperties(
  val media: MediaProperties = MediaProperties(),
  val detail: DetailProperties = DetailProperties(),
  val search: SearchProperties = SearchProperties(),
  val photos: PhotosProperties = PhotosProperties(),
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
    /** Minimum pause between two GBIF occurrence calls of the whole process. */
    val gbifMinInterval: Duration = Duration.ofMillis(350),
    /** Failed fills in a row that open the circuit breaker, which every fill lane shares. */
    val breakerFailures: Int = 3,
    /** How long an open circuit breaker skips every fill. */
    val breakerCooldown: Duration = Duration.ofSeconds(60),
  )

  /**
   * GBIF read-through of the quiz detail: a species with nothing to show gets its media fetched
   * on demand, in the background, at a pace that keeps GBIF from blocking the server.
   */
  class DetailProperties(
    /**
     * Off by default: the cache is filled by the GBIF occurrence import, and the
     * detail serves the cache only. true restores the on-demand fill, with the same guards.
     */
    val enabled: Boolean = false,
    /**
     * Observations asked from GBIF for a taxon filled on demand. Higher than the CLI ceiling
     * ([MediaProperties.maxObservationsPerTaxon]) so that one fill gives a choice of images.
     */
    val topUpTarget: Int = 20,
    /**
     * A taxon is filled when it has fewer observations to show than this. 1 fills only taxa
     * without any image; 3 would also complete taxa that have one or two.
     */
    val topUpBelow: Int = 1,
    /** How long a detail read waits for its fills before answering with PENDING species. */
    val waitBudget: Duration = Duration.ofSeconds(4),
    /** Fills one detail read may ask for; the other taxa stay PENDING until a later read. */
    val maxTaxaPerRequest: Int = 10,
    /** Taxa queued or running at once; past it, a fill is skipped. */
    val maxQueue: Int = 50,
  )

  /**
   * Background fill asked by the species search, for the taxa of the served page that have no
   * image. It never delays the search response.
   */
  class SearchProperties(
    val enabled: Boolean = true,
    /** Observations asked from GBIF for a taxon. */
    val topUpTarget: Int = 20,
    /** One page, so that the images of a result page arrive within a few seconds. */
    val fetchPages: Int = 1,
    /** Taxa waiting at once; past it, the oldest ones are evicted. */
    val maxQueue: Int = 30,
    /** Search fills in a row after which a waiting quiz detail fill goes first. */
    val burst: Int = 3,
  )

  /**
   * Background fill asked by the read of the photos of a taxon, for a registered species with few
   * stored photos. It uses the queue and the fetch settings of [DetailProperties], and works while
   * the detail fill is off.
   */
  class PhotosProperties(
    val enabled: Boolean = true,
    /** A species is filled when it has fewer observations with a displayable image than this. */
    val topUpBelow: Int = 20,
    /** How long a read of a species without any photo waits for its fill before answering. */
    val waitBudget: Duration = Duration.ofSeconds(4),
  )
}
