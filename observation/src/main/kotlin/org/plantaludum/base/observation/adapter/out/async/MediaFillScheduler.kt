package org.plantaludum.base.observation.adapter.out.async

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonMediaRefreshedEvent
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.logging.LoggerDelegate
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded, single-flight GBIF media fills for the quiz detail read path.
 *
 * - **Owned by the scheduler**: fills run in this scope, not in the request. A reader that stops
 *   waiting (wait budget, cancelled request) does not stop the fill, and the next read finds it.
 * - **One at a time**: the scope runs one fill at a time; the GBIF calls are also paced by
 *   `PacedGbifOccurrenceClient`.
 * - **Single-flight**: a taxon already queued or running returns the same ticket.
 * - **Bounded queue**: past [Settings.maxQueue] taxa in flight, a request is skipped at once.
 * - **Circuit breaker**: after [Settings.breakerFailures] failed fills in a row, every request is
 *   skipped for [Settings.breakerCooldown], so a degraded GBIF is not hammered. A success closes it.
 * - **Guarded**: the refresh is never forced, so the per-taxon anti-retry TTLs still apply.
 * - **Silent**: a failure becomes [MediaFillResult.Failed]; it is logged, never thrown.
 */
internal class MediaFillScheduler(
    private val refresh: suspend (RefreshTaxonMediaCommand) -> Either<ApplicationError, TaxonMediaRefreshedEvent>,
    private val settings: Settings,
    private val now: () -> Long = System::currentTimeMillis,
    dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : MediaFillPort, AutoCloseable {

    data class Settings(
        val enabled: Boolean,
        val fetchTarget: Int,
        val fetchPages: Int,
        val maxQueue: Int,
        val breakerFailures: Int,
        val breakerCooldown: Duration,
    )

    private val log by LoggerDelegate()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineName("media-fill"))
    private val inFlight = ConcurrentHashMap<String, Deferred<MediaFillResult>>()
    private val lock = Any()
    private var consecutiveFailures = 0
    private var breakerOpenUntil = 0L

    override fun request(taxonIds: List<String>): Map<String, Deferred<MediaFillResult>> =
        taxonIds.distinct().associateWith(::ticketFor)

    private fun ticketFor(taxonId: String): Deferred<MediaFillResult> {
        if (!settings.enabled) return skipped("media fills are disabled")
        if (breakerIsOpen()) return skipped("circuit breaker open")
        synchronized(lock) {
            inFlight[taxonId]?.let { return it }
            if (inFlight.size >= settings.maxQueue) return skipped("fill queue full")
            val ticket = scope.async(start = CoroutineStart.LAZY) { fill(taxonId) }
            inFlight[taxonId] = ticket
            ticket.invokeOnCompletion { inFlight.remove(taxonId, ticket) }
            ticket.start()
            return ticket
        }
    }

    private suspend fun fill(taxonId: String): MediaFillResult {
        // The breaker can open while this taxon waits in the queue.
        if (breakerIsOpen()) return MediaFillResult.Skipped("circuit breaker open")
        val command = RefreshTaxonMediaCommand(
            taxonId = taxonId,
            force = false,
            maxNewObservations = settings.fetchTarget,
            fetchTarget = settings.fetchTarget,
            fetchPages = settings.fetchPages,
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
        log.warn("Media fill failed for taxonId=$taxonId: $reason")
        synchronized(lock) {
            consecutiveFailures++
            if (consecutiveFailures >= settings.breakerFailures) {
                breakerOpenUntil = now() + settings.breakerCooldown.toMillis()
                consecutiveFailures = 0
                log.warn("Media fills paused for ${settings.breakerCooldown} after ${settings.breakerFailures} failures in a row")
            }
        }
        return MediaFillResult.Failed(reason)
    }

    private fun breakerIsOpen(): Boolean = synchronized(lock) { now() < breakerOpenUntil }

    private fun skipped(reason: String): Deferred<MediaFillResult> = CompletableDeferred(MediaFillResult.Skipped(reason))

    override fun close() {
        scope.cancel()
    }
}
