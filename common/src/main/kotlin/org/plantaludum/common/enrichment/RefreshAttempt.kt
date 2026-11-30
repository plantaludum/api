package org.plantaludum.common.enrichment

import java.time.Instant

/**
 * The last refresh attempt recorded for one enrichment target (a taxon, in practice).
 *
 * Persisting the [outcome] alongside [at] is what lets [RefreshGuard] apply a short retry window
 * after a failure and a long one after an empty answer, without a second column or a second rule.
 */
data class RefreshAttempt(
    val at: Instant,
    val outcome: RefreshOutcome,
)
