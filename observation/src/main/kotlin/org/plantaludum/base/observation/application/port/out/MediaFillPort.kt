package org.plantaludum.base.observation.application.port.out

import kotlinx.coroutines.Deferred
import org.plantaludum.common.enrichment.RefreshOutcome

/**
 * Asks for the media cache of taxa to be filled from GBIF, outside of the caller's request.
 * Each ticket completes when its fill ends; the caller may stop waiting without cancelling it.
 */
internal interface MediaFillPort {
    fun request(taxonIds: List<String>): Map<String, Deferred<MediaFillResult>>
}

internal sealed interface MediaFillResult {
    /** The refresh ran; [outcome] says whether GBIF had anything new. */
    data class Filled(val outcome: RefreshOutcome) : MediaFillResult

    /** No refresh ran: fills disabled, queue full or circuit breaker open. */
    data class Skipped(val reason: String) : MediaFillResult

    data class Failed(val reason: String) : MediaFillResult
}
