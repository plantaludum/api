package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.plantaludum.base.observation.application.port.`in`.RunQuizEnrichment
import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.QuizBatchStorePort
import org.plantaludum.base.observation.application.port.out.QuizDownloadPort
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.common.logging.LoggerDelegate
import java.time.Clock
import java.time.Duration
import kotlin.random.Random

/**
 * Drives one batch through its remote life. The only POST is made from SUBMITTING, a state that is
 * never re-entered: everything after it (timeouts, lost leases, restarts) goes through
 * reconciliation against the account history, which can attach a key but never create one.
 */
internal class ProcessQuizDownloadUseCase(
    private val store: QuizBatchStorePort,
    private val prepare: PrepareQuizDownloadUseCase,
    private val gbif: QuizDownloadPort,
    private val filter: GbifOccurrenceFilter,
    private val clock: Clock,
    private val maxRecords: Long,
) : RunQuizEnrichment {
    private val log by LoggerDelegate()

    override suspend fun processNext(): Boolean {
        val lease = store.claimRemote() ?: prepare.next() ?: return false
        keepBatchLease(store, lease) {
            when (lease.state) {
                BatchState.SUBMITTING -> submit(lease)
                BatchState.UNCERTAIN -> reconcile(lease)
                BatchState.POLLING, BatchState.DONE -> poll(lease)
                BatchState.SUSPENDED, BatchState.READY_TO_SAVE, BatchState.IMPORTING, BatchState.FAILED,
                BatchState.ARCHIVE_HELD, BatchState.DIAGNOSING, BatchState.QUOTA ->
                    error("Invalid GBIF batch state for remote processing: ${lease.state}")
            }
        }
        return true
    }

    private fun selection(lease: BatchLease) = filter.copy(selection = GbifTaxonSelection.Species(lease.species))

    private suspend fun submit(lease: BatchLease) {
        val filter = selection(lease)
        if (gbif.fingerprint(filter) != lease.filterSha256) {
            store.defer(lease, BatchState.UNCERTAIN, POLL_INTERVAL, "FILTER_MISMATCH")
            return
        }
        if (!store.owned(lease)) return
        when (val result = gbif.submit(filter)) {
            is Either.Right -> attach(lease, result.value)
            is Either.Left -> when (val problem = result.value.problem) {
                DownloadProblem.MISSING_ACCOUNT -> store.fail(lease, EnrichmentReason.ACCOUNT_MISSING)
                DownloadProblem.REFUSED -> store.fail(lease, EnrichmentReason.SUBMISSION_REFUSED)
                DownloadProblem.QUOTA -> store.quota(lease, POLL_INTERVAL.coerceAtLeast(result.value.retryAfter ?: Duration.ZERO))
                DownloadProblem.UNCERTAIN, DownloadProblem.UNAVAILABLE, DownloadProblem.OVERSIZE, DownloadProblem.INVALID_ARCHIVE -> {
                    log.warn("GBIF quiz batch {} submission requires reconciliation: {}", lease.id, problem)
                    store.defer(lease, BatchState.UNCERTAIN, Duration.ZERO, "SUBMISSION_UNCERTAIN")
                }
            }
        }
    }

    private suspend fun reconcile(lease: BatchLease) {
        val filter = selection(lease)
        if (gbif.fingerprint(filter) != lease.filterSha256) {
            log.warn("GBIF quiz batch {} has an unverifiable frozen filter", lease.id)
            store.defer(lease, BatchState.UNCERTAIN, HISTORY_INTERVAL, "FILTER_MISMATCH")
            return
        }
        when (val history = gbif.history(
            filter, lease.frozenAt.minus(CLOCK_SKEW), lease.frozenAt.plus(SUBMIT_WINDOW).plus(CLOCK_SKEW),
        )) {
            is Either.Left -> store.defer(lease, BatchState.UNCERTAIN, retryDelay(history.value, lease.attempts), "HISTORY_UNAVAILABLE",
                (lease.attempts + 1).coerceAtMost(5))
            is Either.Right -> {
                val key = history.value.matchingKeys.singleOrNull()
                if (key != null) {
                    attach(lease, key)
                    return
                }
                log.warn("GBIF quiz batch {} remains uncertain: {} verified matches", lease.id, history.value.matchingKeys.size)
                store.grantAccountSlot(lease, if (history.value.active) Duration.ZERO else HISTORY_INTERVAL.plusSeconds(10))
                store.defer(lease, BatchState.UNCERTAIN, HISTORY_INTERVAL, "SUBMISSION_UNVERIFIED")
            }
        }
    }

    private suspend fun attach(lease: BatchLease, key: String) {
        when (store.attach(lease, key)) {
            AttachResult.ATTACHED -> Unit
            AttachResult.ACCOUNT_BUSY -> {
                log.warn("GBIF quiz batch {} waits to attach key {}: another download is active for the account", lease.id, key)
                // Revokes any account grant, so that no further batch is frozen ahead of this existing request.
                store.grantAccountSlot(lease, Duration.ZERO)
                store.defer(lease, BatchState.UNCERTAIN, POLL_INTERVAL, "ATTACH_ACCOUNT_BUSY")
            }
            AttachResult.KEY_IN_USE -> {
                log.warn("GBIF quiz batch {} key {} already belongs to another batch", lease.id, key)
                store.defer(lease, BatchState.UNCERTAIN, HISTORY_INTERVAL, "DOWNLOAD_KEY_CONFLICT")
            }
            // Nothing can be written without the lease; the log keeps the key for the next reconciliation or the operator.
            AttachResult.LEASE_LOST -> log.warn("GBIF quiz batch {} lost its lease before key {} was stored", lease.id, key)
        }
    }

    private suspend fun poll(lease: BatchLease) {
        val key = checkNotNull(lease.key)
        when (val result = gbif.poll(key)) {
            is Either.Left -> {
                val attempts = (lease.attempts + 1).coerceAtMost(5)
                val suspend = lease.state != BatchState.DONE && (attempts >= 5 || overdue(lease))
                if (suspend || attempts == 5) log.warn("GBIF quiz batch {} key {}: metadata unavailable", lease.id, key)
                store.defer(lease, if (suspend) BatchState.SUSPENDED else lease.state, retryDelay(result.value, lease.attempts),
                    "POLL_UNAVAILABLE", attempts)
            }
            is Either.Right -> applyStatus(lease, result.value)
        }
    }

    private suspend fun applyStatus(lease: BatchLease, status: GbifDownloadStatus) {
        when {
            lease.state == BatchState.DONE -> store.defer(lease, BatchState.DONE, HISTORY_INTERVAL, attempts = 0, status = status)
            status.status in REMOTE_FAILURES -> store.fail(lease, EnrichmentReason.REMOTE_FAILURE, status = status)
            status.status == "SUCCEEDED" && (status.totalRecords ?: 0) > maxRecords ->
                store.holdArchive(lease, EnrichmentReason.LIMIT, EnrichmentOutcome.OVERSIZE, status)
            status.status == "SUCCEEDED" && !status.downloadLink.isNullOrBlank() ->
                store.defer(lease, BatchState.READY_TO_SAVE, Duration.ZERO, attempts = 0, status = status)
            status.status == lease.remoteStatus && overdue(lease) -> {
                log.warn("GBIF quiz batch {} key {} suspended without progress", lease.id, lease.key)
                store.defer(lease, BatchState.SUSPENDED, POLL_INTERVAL, "POLL_STALLED", status = status)
            }
            else -> store.defer(lease, BatchState.POLLING, POLL_INTERVAL, attempts = 0, status = status)
        }
    }

    private fun overdue(lease: BatchLease) = Duration.between(lease.lastProgressAt, clock.instant()) >= Duration.ofHours(24)

    private fun retryDelay(failure: DownloadFailure, attempt: Int): Duration {
        val minutes = listOf(1L, 2L, 4L, 8L, 15L)[attempt.coerceIn(0, 4)]
        return Duration.ofMinutes(minutes).plusSeconds(Random.nextLong(1, 21)).coerceAtLeast(failure.retryAfter ?: Duration.ZERO)
    }

    private companion object {
        val POLL_INTERVAL: Duration = Duration.ofSeconds(60)

        /** From the freeze to the latest moment the single POST can still reach GBIF. */
        val SUBMIT_WINDOW: Duration = Duration.ofSeconds(60)

        // The window compares our database clock with GBIF's. Widening it cannot cause a second POST and
        // cannot match an earlier batch with the same predicate, whose species wait at least 1 h.
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)
        val HISTORY_INTERVAL: Duration = Duration.ofMinutes(5)
        val REMOTE_FAILURES = setOf("FAILED", "KILLED", "CANCELLED", "FILE_ERASED")
    }
}

internal suspend fun <T> keepBatchLease(store: QuizBatchStorePort, lease: BatchLease, work: suspend () -> T): T {
    try {
        return coroutineScope {
            val operation = async { work() }
            val heartbeat = launch {
                while (true) {
                    delay(20_000)
                    if (!store.renew(lease)) {
                        operation.cancel()
                        return@launch
                    }
                }
            }
            try {
                operation.await()
            } finally {
                heartbeat.cancel()
            }
        }
    } catch (cancelled: CancellationException) {
        withContext(NonCancellable) {
            runCatching {
                val state = if (lease.state == BatchState.SUBMITTING) BatchState.UNCERTAIN else lease.state
                store.defer(lease, state, Duration.ZERO, "LEASE_INTERRUPTED")
            }
        }
        throw cancelled
    }
}
