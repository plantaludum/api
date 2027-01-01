package org.plantaludum.base.observation.adapter.out.async

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonMediaRefreshedEvent
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.observedJob
import java.time.Duration

/**
 * Bounded, single-flight GBIF media fills for the species search, the quiz detail and the photos
 * of a taxon.
 *
 * - **Owned by the scheduler**: fills run in this scope, not in the request. A reader that stops
 *   waiting does not stop the fill, and the next read finds it.
 * - **One at a time**: a single worker serves both lanes; the GBIF calls are also paced by
 *   `PacedGbifOccurrenceClient`.
 * - **Search lane**: the newest request first, in the order of its page. A new request of the same
 *   requester drops what only that requester still waits for, and past [Lane.maxQueue] the oldest
 *   waiting taxa are evicted, so that the worker follows what users look at now.
 * - **Detail lane**: first in, first out; past [Lane.maxQueue] taxa a request is skipped at once.
 *   The photos of a taxon use this lane, its queue and its fetch settings, behind
 *   [Settings.photosEnabled] instead of the switch of the detail.
 * - **No starvation**: after [Settings.searchBurst] search fills in a row, a waiting detail fill
 *   goes first.
 * - **Single-flight**: a taxon already queued or running returns the same ticket in both lanes.
 * - **Circuit breaker**: after [Settings.breakerFailures] failed fills in a row, every request is
 *   skipped for [Settings.breakerCooldown], so a degraded GBIF is not hammered. A success closes it.
 * - **Guarded**: the refresh is never forced, so the per-taxon anti-retry TTLs still apply.
 * - **Silent**: a failure becomes [MediaFillResult.Failed]; it is logged, never thrown.
 * - **Measured**: each fill is one job pass with its own trace, not the trace of the request
 *   that asked for it.
 *
 * A dropped or evicted taxon has no refresh attempt recorded, so a later request queues it again.
 * The queues live in memory and are lost on restart.
 */
internal class MediaFillScheduler(
    private val refresh: suspend (RefreshTaxonMediaCommand) -> Either<ApplicationError, TaxonMediaRefreshedEvent>,
    private val settings: Settings,
    private val now: () -> Long = System::currentTimeMillis,
    dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : MediaFillPort, AutoCloseable {

    data class Lane(
        val enabled: Boolean,
        val fetchTarget: Int,
        val fetchPages: Int,
        val maxQueue: Int,
    )

    data class Settings(
        val detail: Lane,
        val search: Lane,
        /** Whether the photos of a taxon may ask for a fill, which then runs in the detail lane. */
        val photosEnabled: Boolean,
        val searchBurst: Int,
        val breakerFailures: Int,
        val breakerCooldown: Duration,
    )

    private class Entry(val taxonId: String) {
        val ticket = CompletableDeferred<MediaFillResult>()

        /** Searches waiting for this taxon; empty when only a quiz detail does. */
        val requesterKeys = mutableSetOf<String>()
        var wantedByDetail = false
    }

    private val log = structuredLogger(MediaFillScheduler::class)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineName("media-fill"))

    // Everything below is guarded by `lock`.
    private val lock = Any()
    private val entries = mutableMapOf<String, Entry>()
    private val searchQueue = ArrayDeque<Entry>()
    private val detailQueue = ArrayDeque<Entry>()
    private var runningDetail = false
    private var searchFillsInARow = 0
    private var workerRunning = false
    private var consecutiveFailures = 0
    private var breakerOpenUntil = 0L

    override fun request(taxonIds: List<String>, lane: FillLane): Map<String, Deferred<MediaFillResult>> =
        synchronized(lock) {
            val tickets = when (lane) {
                is FillLane.Search -> requestForSearch(taxonIds.distinct(), lane.requesterKey)
                FillLane.Detail -> taxonIds.distinct().associateWith { requestForDetail(it, settings.detail.enabled) }
                FillLane.Photos -> taxonIds.distinct().associateWith { requestForDetail(it, settings.photosEnabled) }
            }
            startWorker()
            tickets
        }

    override fun isInFlight(taxonId: String): Boolean = synchronized(lock) { taxonId in entries }

    private fun requestForDetail(taxonId: String, enabled: Boolean): Deferred<MediaFillResult> {
        if (!enabled) return skipped(DISABLED)
        if (breakerIsOpen()) return skipped(BREAKER_OPEN)
        entries[taxonId]?.let {
            // A taxon that a search also waits for keeps its place in the search lane.
            it.wantedByDetail = true
            return it.ticket
        }
        val occupied = detailQueue.size + if (runningDetail) 1 else 0
        if (occupied >= settings.detail.maxQueue) return skipped("fill queue full")
        val entry = Entry(taxonId).apply { wantedByDetail = true }
        entries[taxonId] = entry
        detailQueue.addLast(entry)
        return entry.ticket
    }

    private fun requestForSearch(taxonIds: List<String>, requesterKey: String): Map<String, Deferred<MediaFillResult>> {
        if (!settings.search.enabled) return taxonIds.associateWith { skipped(DISABLED) }
        dropSuperseded(requesterKey, keep = taxonIds.toSet())
        if (breakerIsOpen()) return taxonIds.associateWith { skipped(BREAKER_OPEN) }

        val batch = mutableListOf<Entry>()
        val tickets = taxonIds.associateWith { taxonId ->
            val known = entries[taxonId]
            val entry = known ?: Entry(taxonId).also { entries[taxonId] = it }
            entry.requesterKeys += requesterKey
            // A known taxon that is in neither queue is being filled now.
            if (known == null || searchQueue.remove(entry) || detailQueue.remove(entry)) batch += entry
            entry.ticket
        }
        searchQueue.addAll(0, batch)
        while (searchQueue.size > settings.search.maxQueue) drop(searchQueue.removeLast(), "evicted")
        return tickets
    }

    private fun dropSuperseded(requesterKey: String, keep: Set<String>) {
        val abandoned = searchQueue.filter { requesterKey in it.requesterKeys && it.taxonId !in keep }
        abandoned.forEach { entry ->
            entry.requesterKeys -= requesterKey
            if (entry.requesterKeys.isEmpty()) {
                searchQueue.remove(entry)
                drop(entry, "superseded")
            }
        }
    }

    /** Ends the wait of the searches for [entry], which is in no queue. A quiz detail keeps it. */
    private fun drop(entry: Entry, reason: String) {
        entry.requesterKeys.clear()
        if (entry.wantedByDetail) {
            detailQueue.addLast(entry)
        } else {
            entries.remove(entry.taxonId)
            entry.ticket.complete(MediaFillResult.Skipped(reason))
        }
    }

    private fun startWorker() {
        if (workerRunning || (searchQueue.isEmpty() && detailQueue.isEmpty())) return
        workerRunning = true
        scope.launch { drain() }
    }

    private suspend fun drain() {
        while (true) {
            val entry = synchronized(lock) { next().also { if (it == null) workerRunning = false } } ?: return
            val result = observedJob(JOB) { fill(entry) }
            synchronized(lock) {
                runningDetail = false
                entries.remove(entry.taxonId)
            }
            entry.ticket.complete(result)
        }
    }

    private fun next(): Entry? {
        val detailGoesFirst = detailQueue.isNotEmpty() &&
            (searchQueue.isEmpty() || searchFillsInARow >= settings.searchBurst)
        if (detailGoesFirst) {
            searchFillsInARow = 0
            runningDetail = true
            return detailQueue.removeFirst()
        }
        return searchQueue.removeFirstOrNull()?.also { searchFillsInARow++ }
    }

    private suspend fun fill(entry: Entry): MediaFillResult {
        // The breaker can open while this taxon waits in the queue.
        if (breakerIsOpen()) return MediaFillResult.Skipped(BREAKER_OPEN)
        val taxonId = entry.taxonId
        // A detail asks for more pages than a search, so a shared taxon is filled as for a detail.
        val lane = synchronized(lock) { if (entry.wantedByDetail) settings.detail else settings.search }
        val command = RefreshTaxonMediaCommand(
            taxonId = taxonId,
            force = false,
            maxNewObservations = lane.fetchTarget,
            fetchTarget = lane.fetchTarget,
            fetchPages = lane.fetchPages,
        )
        return try {
            refresh(command).fold(
                { error -> failed(taxonId, error.message) },
                { event ->
                    if (event.outcome == RefreshOutcome.FAILED) failed(taxonId, event.detail ?: "refresh failed")
                    else succeeded(event.outcome)
                },
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            failed(taxonId, ex.message ?: ex::class.simpleName.orEmpty())
        }
    }

    private fun succeeded(outcome: RefreshOutcome): MediaFillResult {
        synchronized(lock) { consecutiveFailures = 0 }
        return MediaFillResult.Filled(outcome)
    }

    private fun failed(taxonId: String, reason: String): MediaFillResult {
        log.atWarn {
            message = "Media fill failed"
            fields(LogFields.TAXON_ID to taxonId, LogFields.ERROR_MESSAGE to reason)
        }
        synchronized(lock) {
            consecutiveFailures++
            if (consecutiveFailures >= settings.breakerFailures) {
                breakerOpenUntil = now() + settings.breakerCooldown.toMillis()
                consecutiveFailures = 0
                log.atWarn {
                    message = "Media fills paused after failures in a row"
                    fields("pause" to settings.breakerCooldown, "failures" to settings.breakerFailures)
                }
            }
        }
        return MediaFillResult.Failed(reason)
    }

    private fun breakerIsOpen(): Boolean = synchronized(lock) { now() < breakerOpenUntil }

    private fun skipped(reason: String): Deferred<MediaFillResult> = CompletableDeferred(MediaFillResult.Skipped(reason))

    override fun close() {
        scope.cancel()
        synchronized(lock) { entries.values.forEach { it.ticket.cancel() } }
    }

    private companion object {
        const val DISABLED = "media fills are disabled"
        const val BREAKER_OPEN = "circuit breaker open"
        const val JOB = "media-fill"
    }
}
