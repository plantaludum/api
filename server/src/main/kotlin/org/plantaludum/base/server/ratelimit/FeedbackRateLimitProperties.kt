package org.plantaludum.base.server.ratelimit

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Rate limit of `POST /api/v1/feedback`, per account or per client address, and per server
 * instance. [maxClients] bounds the memory of the buckets: past it, the least recently used
 * callers lose their bucket. A bucket unused for [idleExpiry] is dropped, so [idleExpiry] must stay
 * longer than [period]: a shorter one would give a caller a full bucket again before its period
 * is over.
 */
@ConfigurationProperties(prefix = "plantaludum.rate-limit.feedback")
class FeedbackRateLimitProperties(
    val requests: Long = 5,
    val period: Duration = Duration.ofHours(1),
    val maxClients: Long = 100_000,
    val idleExpiry: Duration = Duration.ofHours(2),
)
