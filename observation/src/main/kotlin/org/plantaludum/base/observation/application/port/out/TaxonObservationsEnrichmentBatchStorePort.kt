package org.plantaludum.base.observation.application.port.out

import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import java.time.Duration
import java.time.Instant
import java.util.UUID

internal enum class BatchState {
    SUBMITTING, UNCERTAIN, POLLING, SUSPENDED, READY_TO_SAVE, IMPORTING, DIAGNOSING, DONE, FAILED, ARCHIVE_HELD, QUOTA,
}

internal sealed interface SpeciesEstimate {
    data class Count(val value: Long) : SpeciesEstimate
    data class Refused(val reason: EnrichmentReason) : SpeciesEstimate
    data class Retry(val delay: Duration) : SpeciesEstimate
    data object NoLongerSpecies : SpeciesEstimate
}

internal data class BatchLease(
    val id: UUID,
    val token: UUID,
    val state: BatchState,
    val species: List<String>,
    val frozenAt: Instant,
    val lastProgressAt: Instant,
    val filterSha256: String,
    val target: Int,
    val key: String?,
    val remoteStatus: String?,
    val attempts: Int,
    val doi: String?,
    val downloadLink: String?,
    val sizeBytes: Long?,
    val zipSha256: String?,
    val lastError: String? = null,
)

/** Batch error that ends the automatic probes: GBIF keeps refusing to describe the key, so an operator decides. */
internal const val POLL_REFUSED_FINAL = "POLL_REFUSED_FINAL"

/** Why a verified download key was, or was not, stored on the batch. */
internal enum class AttachResult { ATTACHED, ACCOUNT_BUSY, KEY_IN_USE, LEASE_LOST }

/**
 * Durable state of the GBIF download batches. Every write is fenced by the lease token: a holder
 * whose lease expired, or was taken over, changes nothing.
 */
internal interface TaxonObservationsEnrichmentBatchStorePort {
    suspend fun waiting(): List<String>
    suspend fun freeze(estimates: Map<String, SpeciesEstimate>, fingerprint: (List<String>) -> String): BatchLease?
    suspend fun claimRemote(): BatchLease?
    suspend fun claimImport(): BatchLease?
    suspend fun claimDiagnostics(): BatchLease?
    suspend fun renew(lease: BatchLease): Boolean
    suspend fun owned(lease: BatchLease): Boolean
    suspend fun attach(lease: BatchLease, key: String): AttachResult
    suspend fun defer(
        lease: BatchLease, state: BatchState, delay: Duration, error: String? = null,
        attempts: Int = lease.attempts, status: GbifDownloadStatus? = null,
    )
    suspend fun grantAccountSlot(lease: BatchLease, delay: Duration)
    suspend fun quota(lease: BatchLease, delay: Duration)
    suspend fun fail(
        lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome = EnrichmentOutcome.FAILED,
        status: GbifDownloadStatus? = null,
    )
    suspend fun holdArchive(lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome, status: GbifDownloadStatus? = null)
    suspend fun registerArchive(lease: BatchLease, sha256: String): Boolean
    suspend fun importCompleted(id: UUID): Boolean
    suspend fun mayPurgeArchive(id: UUID, olderThanDay: Boolean): Boolean
    suspend fun pendingDiagnostics(lease: BatchLease): List<String>
    suspend fun postponeDiagnostic(lease: BatchLease, species: String, delay: Duration)
    suspend fun finishDiagnostic(lease: BatchLease, species: String, taxonExists: Boolean)
    suspend fun finishOrAwaitDiagnostics(lease: BatchLease): Boolean
}
