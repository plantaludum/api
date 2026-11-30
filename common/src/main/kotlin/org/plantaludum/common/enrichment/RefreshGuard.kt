package org.plantaludum.common.enrichment

import java.time.Duration
import java.time.Instant

/**
 * The single anti-retry rule shared by every enrichment refresh.
 *
 * A target that was never attempted is always due. Otherwise the wait depends on the previous
 * outcome: [RefreshOutcome.FAILED] retries after [failedTtl], every other recorded outcome after
 * [ttl]. Callers never need to duplicate this decision — the guard lives next to the use case, so
 * any future caller (CLI, admin endpoint, read-path top-up) inherits it.
 */
object RefreshGuard {

    fun isDue(
        last: RefreshAttempt?,
        now: Instant,
        ttl: Duration,
        failedTtl: Duration,
    ): Boolean {
        if (last == null) return true
        val wait = if (last.outcome == RefreshOutcome.FAILED) failedTtl else ttl
        return !now.isBefore(last.at.plus(wait))
    }
}
