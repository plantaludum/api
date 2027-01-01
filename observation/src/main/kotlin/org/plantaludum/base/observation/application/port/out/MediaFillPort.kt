package org.plantaludum.base.observation.application.port.out

import kotlinx.coroutines.Deferred
import org.plantaludum.common.enrichment.RefreshOutcome

/**
 * Asks for the media cache of taxa to be filled from GBIF, outside of the caller's request.
 * Each ticket completes when its fill ends; the caller may stop waiting without cancelling it.
 */
internal interface MediaFillPort {
    /**
     * One ticket per distinct taxon, in the queue of [lane]. A taxon already queued or running
     * keeps one ticket, whatever the lanes that ask for it.
     *
     * A [FillLane.Search] request is the whole current page of one requester: it replaces the taxa
     * that this requester still has waiting, also when [taxonIds] is empty.
     */
    fun request(taxonIds: List<String>, lane: FillLane): Map<String, Deferred<MediaFillResult>>

    /** True while a fill of [taxonId] is waiting or running. */
    fun isInFlight(taxonId: String): Boolean
}

/** Who waits for a fill, which decides its place in the queue. */
internal sealed interface FillLane {
    /** A species search: the newest request is served first. [requesterKey] identifies one user. */
    data class Search(val requesterKey: String) : FillLane

    /** A quiz detail: served in the order of the requests. */
    data object Detail : FillLane

    /**
     * The photos of a taxon: queued and filled as for a [Detail], with a switch of its own, so
     * that it works while the fills of the quiz detail are off.
     */
    data object Photos : FillLane
}

internal sealed interface MediaFillResult {
    /** The refresh ran; [outcome] says whether GBIF had anything new. */
    data class Filled(val outcome: RefreshOutcome) : MediaFillResult

    /**
     * No refresh ran: fills disabled, queue full, circuit breaker open, or the request was evicted
     * or replaced while it waited.
     */
    data class Skipped(val reason: String) : MediaFillResult

    data class Failed(val reason: String) : MediaFillResult
}
