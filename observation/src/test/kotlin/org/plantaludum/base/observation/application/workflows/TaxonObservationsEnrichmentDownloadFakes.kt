package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.DownloadHistory
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.application.port.out.SavedTaxonObservationsEnrichmentArchive
import org.plantaludum.base.observation.application.port.out.SpeciesEstimate
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID

internal val QUIZ_FILTER = GbifOccurrenceFilter(
    "50c9509d-22c7-4a22-a47d-8c48425ef4a7", "P", "7ddf754f-d193-4cc9-b351-99906754a03b",
    listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"),
)

internal fun batchLease(
    state: BatchState,
    key: String? = null,
    attempts: Int = 0,
    remoteStatus: String? = null,
    lastProgressAt: Instant = Instant.parse("2026-12-15T10:00:00Z"),
    fingerprint: String = "fp",
    lastError: String? = null,
) = BatchLease(
    UUID.randomUUID(), UUID.randomUUID(), state, listOf("A", "B"), Instant.parse("2026-12-15T10:00:00Z"),
    lastProgressAt, fingerprint, 1_000, key, remoteStatus, attempts, null, null, null, null, lastError,
)

internal sealed interface StoreCall {
    data class Attach(val key: String) : StoreCall
    data class Defer(val state: BatchState, val delay: Duration, val error: String?, val attempts: Int) : StoreCall
    data class Grant(val delay: Duration) : StoreCall
    data class Quota(val delay: Duration) : StoreCall
    data class Fail(val reason: EnrichmentReason, val outcome: EnrichmentOutcome) : StoreCall
    data class Hold(val reason: EnrichmentReason, val outcome: EnrichmentOutcome) : StoreCall
}

internal class RecordingBatchStore(
    var waitingKeys: List<String> = emptyList(),
    var remote: BatchLease? = null,
    var toImport: BatchLease? = null,
) : TaxonObservationsEnrichmentBatchStorePort {
    val calls = mutableListOf<StoreCall>()
    var frozen: Map<String, SpeciesEstimate>? = null

    override suspend fun waiting() = waitingKeys
    override suspend fun freeze(estimates: Map<String, SpeciesEstimate>, fingerprint: (List<String>) -> String): BatchLease? {
        frozen = estimates
        return null
    }
    override suspend fun claimRemote() = remote.also { remote = null }
    override suspend fun claimImport(): BatchLease? = toImport.also { toImport = null }
    override suspend fun claimDiagnostics(): BatchLease? = null
    override suspend fun renew(lease: BatchLease) = true
    override suspend fun owned(lease: BatchLease) = true
    var attachResult = AttachResult.ATTACHED
    override suspend fun attach(lease: BatchLease, key: String): AttachResult {
        calls += StoreCall.Attach(key)
        return attachResult
    }
    override suspend fun defer(lease: BatchLease, state: BatchState, delay: Duration, error: String?, attempts: Int, status: GbifDownloadStatus?) {
        calls += StoreCall.Defer(state, delay, error, attempts)
    }
    override suspend fun grantAccountSlot(lease: BatchLease, delay: Duration) { calls += StoreCall.Grant(delay) }
    override suspend fun quota(lease: BatchLease, delay: Duration) { calls += StoreCall.Quota(delay) }
    override suspend fun fail(lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome, status: GbifDownloadStatus?) {
        calls += StoreCall.Fail(reason, outcome)
    }
    override suspend fun holdArchive(lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome, status: GbifDownloadStatus?) {
        calls += StoreCall.Hold(reason, outcome)
    }
    override suspend fun registerArchive(lease: BatchLease, sha256: String) = true
    override suspend fun importCompleted(id: UUID) = false
    override suspend fun mayPurgeArchive(id: UUID, olderThanDay: Boolean) = false
    override suspend fun pendingDiagnostics(lease: BatchLease) = emptyList<String>()
    override suspend fun postponeDiagnostic(lease: BatchLease, species: String, delay: Duration) = Unit
    override suspend fun finishDiagnostic(lease: BatchLease, species: String, taxonExists: Boolean) = Unit
    override suspend fun finishOrAwaitDiagnostics(lease: BatchLease) = false
}

internal class ScriptedGbif(
    override val accountAvailable: Boolean = true,
) : TaxonObservationsEnrichmentDownloadPort {
    override val accountFingerprint = "account"
    var fingerprintOf: (GbifOccurrenceFilter) -> String = { "fp" }
    var estimateOf: (List<String>) -> Either<DownloadFailure, Long> = { Either.Right(0) }
    var diagnoseOf: (List<String>) -> Either<DownloadFailure, Boolean> = { Either.Right(true) }
    var submitResult: Either<DownloadFailure, String> = Either.Right("KEY")
    var pollResult: Either<DownloadFailure, GbifDownloadStatus> = Either.Right(GbifDownloadStatus("KEY", "RUNNING", null, null, null, null))
    var historyResult: Either<DownloadFailure, DownloadHistory> = Either.Right(DownloadHistory(emptySet(), false))
    val estimates = mutableListOf<List<String>>()
    var submits = 0

    override fun fingerprint(filter: GbifOccurrenceFilter) = fingerprintOf(filter)
    override suspend fun estimate(filter: GbifOccurrenceFilter): Either<DownloadFailure, Long> {
        val keys = (filter.selection as GbifTaxonSelection.Species).keys
        estimates += keys
        return estimateOf(keys)
    }
    override suspend fun diagnose(filter: GbifOccurrenceFilter) = diagnoseOf((filter.selection as GbifTaxonSelection.Species).keys)
    override suspend fun submit(filter: GbifOccurrenceFilter): Either<DownloadFailure, String> {
        submits++
        return submitResult
    }
    override suspend fun poll(key: String): Either<DownloadFailure, GbifDownloadStatus> {
        pollKeys += key
        polled = key
        return pollResult
    }
    var historyWindow: Pair<Instant, Instant>? = null
    override suspend fun history(filter: GbifOccurrenceFilter, since: Instant, until: Instant): Either<DownloadFailure, DownloadHistory> {
        historyWindow = since to until
        return historyResult
    }
    var polled: String? = null
    val pollKeys = mutableListOf<String>()
    var downloadResult: Either<DownloadFailure, SavedTaxonObservationsEnrichmentArchive> = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE))
    val downloads = mutableListOf<Pair<String, Long?>>()
    override suspend fun download(url: String, target: Path, expectedSize: Long?): Either<DownloadFailure, SavedTaxonObservationsEnrichmentArchive> {
        downloads += url to expectedSize
        return downloadResult
    }
}
