package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.LEGACY_ENRICHMENT_DATASET
import org.plantaludum.base.observation.application.port.out.POLL_REFUSED_FINAL
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.logging.withLogContext
import java.time.Clock
import java.time.Duration
import kotlin.random.Random

/**
 * Drives one batch through its remote life. The only POST is made from SUBMITTING, a state that is
 * never re-entered: everything after it (timeouts, lost leases, restarts) goes through
 * reconciliation against the account history, which can attach a key but never create one.
 *
 * A SUSPENDED batch has a known key, so it is probed again by itself with a read of that key, at
 * growing intervals. It keeps the account busy meanwhile, because its download may still be alive.
 */
internal class ProcessTaxonObservationsEnrichmentDownloadUseCase(
    private val store: TaxonObservationsEnrichmentBatchStorePort,
    private val prepare: PrepareTaxonObservationsEnrichmentDownloadUseCase,
    private val gbif: TaxonObservationsEnrichmentDownloadPort,
    private val filter: GbifOccurrenceFilter,
    private val clock: Clock,
    private val maxRecords: Long,
) : RunTaxonObservationsEnrichment {
    private val log = structuredLogger(ProcessTaxonObservationsEnrichmentDownloadUseCase::class)

    override suspend fun processNext(): Boolean {
        val lease = store.claimRemote() ?: prepare.next() ?: return false
        keepBatchLease(store, lease) {
            withLogContext(LogFields.BATCH_ID to lease.id, LogFields.DOWNLOAD_KEY to lease.key) {
                when (lease.state) {
                    BatchState.SUBMITTING -> submit(lease)
                    BatchState.UNCERTAIN -> reconcile(lease)
                    BatchState.POLLING, BatchState.SUSPENDED, BatchState.DONE -> poll(lease)
                    BatchState.READY_TO_SAVE, BatchState.IMPORTING, BatchState.FAILED,
                    BatchState.ARCHIVE_HELD, BatchState.DIAGNOSING, BatchState.QUOTA ->
                        error("Invalid GBIF batch state for remote processing: ${lease.state}")
                }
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
                    log.atWarn {
                        message = "GBIF enrichment batch submission requires reconciliation"
                        fields(LogFields.ERROR_TYPE to problem)
                    }
                    store.defer(lease, BatchState.UNCERTAIN, Duration.ZERO, "SUBMISSION_UNCERTAIN")
                }
            }
        }
    }

    private suspend fun reconcile(lease: BatchLease) {
        val current = selection(lease)
        val filter = listOf(current, current.copy(datasetKey = LEGACY_ENRICHMENT_DATASET, humanObservationsOnly = false))
            .firstOrNull { gbif.fingerprint(it) == lease.filterSha256 }
        if (filter == null) {
            log.atWarn { message = "GBIF enrichment batch has an unverifiable frozen filter" }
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
                log.atWarn {
                    message = "GBIF enrichment batch remains uncertain"
                    fields("verified_matches" to history.value.matchingKeys.size)
                }
                store.grantAccountSlot(lease, if (history.value.active) Duration.ZERO else HISTORY_INTERVAL.plusSeconds(10))
                store.defer(lease, BatchState.UNCERTAIN, HISTORY_INTERVAL, "SUBMISSION_UNVERIFIED")
            }
        }
    }

    private suspend fun attach(lease: BatchLease, key: String) {
        when (store.attach(lease, key)) {
            AttachResult.ATTACHED -> Unit
            AttachResult.ACCOUNT_BUSY -> {
                log.atWarn {
                    message = "GBIF enrichment batch waits to attach its key: another download is active for the account"
                    fields(LogFields.DOWNLOAD_KEY to key)
                }
                // Revokes any account grant, so that no further batch is frozen ahead of this existing request.
                store.grantAccountSlot(lease, Duration.ZERO)
                store.defer(lease, BatchState.UNCERTAIN, POLL_INTERVAL, "ATTACH_ACCOUNT_BUSY")
            }
            AttachResult.KEY_IN_USE -> {
                log.atWarn {
                    message = "GBIF enrichment download key already belongs to another batch"
                    fields(LogFields.DOWNLOAD_KEY to key)
                }
                store.defer(lease, BatchState.UNCERTAIN, HISTORY_INTERVAL, "DOWNLOAD_KEY_CONFLICT")
            }
            // Nothing can be written without the lease; the log keeps the key for the next reconciliation or the operator.
            AttachResult.LEASE_LOST -> log.atWarn {
                message = "GBIF enrichment batch lost its lease before its key was stored"
                fields(LogFields.DOWNLOAD_KEY to key)
            }
        }
    }

    private suspend fun poll(lease: BatchLease) {
        val key = checkNotNull(lease.key)
        when (val result = gbif.poll(key)) {
            is Either.Left -> pollFailed(lease, key, result.value)
            is Either.Right -> applyStatus(lease, result.value)
        }
    }

    private suspend fun pollFailed(lease: BatchLease, key: String, failure: DownloadFailure) {
        val attempts = lease.attempts + 1
        val suspend = lease.state != BatchState.DONE &&
            (lease.state == BatchState.SUSPENDED || attempts >= SUSPEND_AFTER || overdue(lease))
        val refused = failure.problem == DownloadProblem.REFUSED
        // One refusal can come from a maintenance page or a proxy; only a repeated one stops the probes.
        val error = when {
            refused && suspend && lease.lastError == POLL_REFUSED -> POLL_REFUSED_FINAL
            refused -> POLL_REFUSED
            else -> "POLL_UNAVAILABLE"
        }
        if (error == POLL_REFUSED_FINAL) {
            log.atWarn { message = "GBIF enrichment download refused again, operator action required" }
        } else if (suspend || attempts == SUSPEND_AFTER) {
            log.atWarn {
                message = "GBIF enrichment download metadata unavailable"
                fields("attempts" to attempts)
            }
        }
        store.defer(
            lease,
            if (suspend) BatchState.SUSPENDED else lease.state,
            if (suspend) suspendedDelay(lease, failure.retryAfter) else retryDelay(failure, lease.attempts),
            error,
            if (suspend) nextSuspendedAttempt(lease) else attempts.coerceAtMost(SUSPEND_AFTER),
        )
    }

    private fun nextSuspendedAttempt(lease: BatchLease): Int =
        if (lease.state == BatchState.SUSPENDED) (lease.attempts.coerceIn(SUSPEND_AFTER, MAX_ATTEMPTS - 1) + 1) else SUSPEND_AFTER

    private fun suspendedDelay(lease: BatchLease, retryAfter: Duration?): Duration {
        val minutes = listOf(15L, 30L, 60L)[(nextSuspendedAttempt(lease) - SUSPEND_AFTER).coerceAtMost(2)]
        return Duration.ofMinutes(minutes).plusSeconds(Random.nextLong(1, 21)).coerceAtLeast(retryAfter ?: Duration.ZERO)
    }

    private suspend fun applyStatus(lease: BatchLease, status: GbifDownloadStatus) {
        if (lease.state == BatchState.SUSPENDED) {
            log.atInfo {
                message = "GBIF answers again for a suspended enrichment download"
                fields("download.status" to status.status)
            }
        }
        when {
            lease.state == BatchState.DONE -> store.defer(lease, BatchState.DONE, HISTORY_INTERVAL, attempts = 0, status = status)
            status.status in REMOTE_FAILURES -> store.fail(lease, EnrichmentReason.REMOTE_FAILURE, status = status)
            status.status == "SUCCEEDED" && (status.totalRecords ?: 0) > maxRecords ->
                store.holdArchive(lease, EnrichmentReason.LIMIT, EnrichmentOutcome.OVERSIZE, status)
            status.status == "SUCCEEDED" && !status.downloadLink.isNullOrBlank() ->
                store.defer(lease, BatchState.READY_TO_SAVE, Duration.ZERO, attempts = 0, status = status)
            status.status == lease.remoteStatus && overdue(lease) -> {
                log.atWarn { message = "GBIF enrichment download suspended without progress" }
                store.defer(
                    lease, BatchState.SUSPENDED, suspendedDelay(lease, null), "POLL_STALLED",
                    nextSuspendedAttempt(lease), status,
                )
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
        const val SUSPEND_AFTER = 5
        const val MAX_ATTEMPTS = 10
        const val POLL_REFUSED = "POLL_REFUSED"

        /** From the freeze to the latest moment the single POST can still reach GBIF. */
        val SUBMIT_WINDOW: Duration = Duration.ofSeconds(60)

        // The window compares our database clock with GBIF's. Widening it cannot cause a second POST and
        // cannot match an earlier batch with the same predicate, whose species wait at least 1 h.
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)
        val HISTORY_INTERVAL: Duration = Duration.ofMinutes(5)
        val REMOTE_FAILURES = setOf("FAILED", "KILLED", "CANCELLED", "FILE_ERASED")
    }
}

internal suspend fun <T> keepBatchLease(store: TaxonObservationsEnrichmentBatchStorePort, lease: BatchLease, work: suspend () -> T): T {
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
                if (state == BatchState.SUSPENDED) {
                    store.defer(lease, state, Duration.ofMinutes(60), lease.lastError)
                } else {
                    store.defer(lease, state, Duration.ZERO, "LEASE_INTERRUPTED")
                }
            }
        }
        throw cancelled
    }
}
