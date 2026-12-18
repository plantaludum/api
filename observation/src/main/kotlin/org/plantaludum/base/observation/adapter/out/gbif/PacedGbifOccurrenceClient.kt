package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError
import java.time.Duration

/**
 * Global pace for every GBIF occurrence call of this process: one call at a time, and at least
 * [minInterval] between the end of a call and the start of the next. It keeps the API polite with
 * GBIF whatever the source of the calls (quiz detail read-through, image top-up, admin ingestion),
 * so that a burst of reads cannot get the server blocked.
 *
 * A single multi-`taxonKey` search was rejected instead: GBIF gives no quota per taxon in one
 * search, so a common species would fill the page and starve the others.
 *
 * [now] and [pause] exist for tests; production uses the monotonic clock and [delay].
 */
internal class PacedGbifOccurrenceClient(
    private val delegate: GbifOccurrenceClientPort,
    private val minInterval: Duration,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : GbifOccurrenceClientPort {

    private val mutex = Mutex()
    private var lastCallEndedAt: Long? = null

    override suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> =
        paced { delegate.fetchObservations(taxonId, limit, offset) }

    override suspend fun fetchEnrichmentPage(taxonId: String, limit: Int, offset: Int): Either<DownloadFailure, RawOccurrencePage> =
        paced { delegate.fetchEnrichmentPage(taxonId, limit, offset) }

    private suspend fun <T> paced(call: suspend () -> T): T =
        mutex.withLock {
            lastCallEndedAt?.let { endedAt ->
                val wait = minInterval.toMillis() - (now() - endedAt)
                if (wait > 0) pause(wait)
            }
            try {
                call()
            } finally {
                lastCallEndedAt = now()
            }
        }
}
