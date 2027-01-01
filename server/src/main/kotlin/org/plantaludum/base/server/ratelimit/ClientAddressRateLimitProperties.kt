package org.plantaludum.base.server.ratelimit

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * A rate limit per client address and per server instance. [maxClients] bounds the memory of the
 * buckets: past it, the least recently used addresses lose their bucket, and a bucket unused for
 * [idleExpiry] is dropped.
 */
interface ClientAddressRateLimit {
    val requests: Long
    val period: Duration
    val maxClients: Long
    val idleExpiry: Duration
}

/** Rate limit of `GET /api/v1/observations/random-images`. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.random-images")
class RandomImagesRateLimitProperties(
    override val requests: Long = 30,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/observations/photo-sources`. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.photo-sources")
class PhotoSourcesRateLimitProperties(
    override val requests: Long = 30,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/observations/taxa/{taxonId}/photos`, counted over all taxa. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.taxon-photos")
class TaxonPhotosRateLimitProperties(
    override val requests: Long = 60,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/taxons/{id}`, counted over all taxa. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.taxon-read")
class TaxonReadRateLimitProperties(
    override val requests: Long = 60,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/taxons/{id}/vernacular-names`, counted over all taxa. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.taxon-vernacular-names")
class TaxonVernacularNamesRateLimitProperties(
    override val requests: Long = 60,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/taxons/{id}/description`, counted over all taxa. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.taxon-description")
class TaxonDescriptionRateLimitProperties(
    override val requests: Long = 60,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit

/** Rate limit of `GET /api/v1/description-schema`. */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.description-schema")
class DescriptionSchemaRateLimitProperties(
    override val requests: Long = 10,
    override val period: Duration = Duration.ofMinutes(1),
    override val maxClients: Long = 100_000,
    override val idleExpiry: Duration = Duration.ofMinutes(10),
) : ClientAddressRateLimit
