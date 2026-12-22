package org.plantaludum.base.server.ratelimit

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Rate limit of `GET /api/v1/observations/random-images`, per client address and per server
 * instance. [maxClients] bounds the memory of the buckets: past it, the least recently used
 * addresses lose their bucket, and a bucket unused for [idleExpiry] is dropped.
 */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.random-images")
class RandomImagesRateLimitProperties(
    val requests: Long = 30,
    val period: Duration = Duration.ofMinutes(1),
    val maxClients: Long = 100_000,
    val idleExpiry: Duration = Duration.ofMinutes(10),
)
