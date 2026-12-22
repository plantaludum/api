package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.LEGACY_ENRICHMENT_DATASET
import org.plantaludum.base.observation.application.port.out.ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentArchiveWorkspacePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDwcaSourcePort
import org.plantaludum.base.observation.application.port.out.SavedTaxonObservationsEnrichmentArchive
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.logging.withLogContext
import org.plantaludum.common.workflow.ServerError
import java.time.Duration

/**
 * Turns a finished download into observations. The batch key is the only source of the archive: a
 * lost or broken file is fetched again under it, never requested again, and its fingerprint must
 * stay the same, because the import cursors are only meaningful for that exact file.
 */
internal class ImportTaxonObservationsEnrichmentDownloadUseCase(
    private val store: TaxonObservationsEnrichmentBatchStorePort,
    private val gbif: TaxonObservationsEnrichmentDownloadPort,
    private val workspace: TaxonObservationsEnrichmentArchiveWorkspacePort,
    private val dwca: TaxonObservationsEnrichmentDwcaSourcePort,
    private val importer: ImportDwcaUseCase,
    private val filter: GbifOccurrenceFilter,
    private val maxRecords: Long,
) : RunTaxonObservationsEnrichment {
    private val log = structuredLogger(ImportTaxonObservationsEnrichmentDownloadUseCase::class)

    override suspend fun processNext(): Boolean {
        val lease = store.claimImport() ?: return false
        keepBatchLease(store, lease) {
            withLogContext(LogFields.BATCH_ID to lease.id, LogFields.DOWNLOAD_KEY to lease.key) { import(lease) }
        }
        return true
    }

    suspend fun diagnoseNext(): Boolean {
        val lease = store.claimDiagnostics() ?: return false
        keepBatchLease(store, lease) {
            for (species in store.pendingDiagnostics(lease)) {
                when (val verified = gbif.diagnose(filter.copy(selection = GbifTaxonSelection.Species(listOf(species))))) {
                    is Either.Left -> store.postponeDiagnostic(
                        lease, species, Duration.ofMinutes(5).coerceAtLeast(verified.value.retryAfter ?: Duration.ZERO),
                    )
                    is Either.Right -> store.finishDiagnostic(lease, species, verified.value)
                }
            }
            store.finishOrAwaitDiagnostics(lease)
        }
        return true
    }

    private suspend fun import(lease: BatchLease) {
        val saved = workspace.find(lease)?.let { Either.Right(it) } ?: download(lease)
        val archive = when (saved) {
            is Either.Left -> return handleFailure(lease, saved.value)
            is Either.Right -> saved.value
        }
        if (lease.zipSha256 != null && lease.zipSha256 != archive.sha256) {
            store.holdArchive(lease, EnrichmentReason.ARCHIVE_MISMATCH, EnrichmentOutcome.FAILED)
            return
        }
        if (!store.registerArchive(lease, archive.sha256)) return
        val legacyFilter = filter.copy(
            datasetKey = LEGACY_ENRICHMENT_DATASET, humanObservationsOnly = false,
            selection = GbifTaxonSelection.Species(lease.species),
        )
        val dataset = filter.datasetKey ?: LEGACY_ENRICHMENT_DATASET.takeIf { gbif.fingerprint(legacyFilter) == lease.filterSha256 }

        when (val unpacked = withContextIO { dwca.unpack(archive.path, maxRecords) }) {
            is Either.Left -> handleFailure(lease, unpacked.value)
            is Either.Right -> when (val result = importer.importTaxonObservationsEnrichmentBatch(lease, dataset, unpacked.value, dwca) { key, species ->
                gbif.confirmSubspecies(filter.checklistKey, key, species)
            }) {
                is Either.Left -> {
                    if ((result.value as? ServerError)?.msg == ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH) {
                        store.holdArchive(lease, EnrichmentReason.ARCHIVE_MISMATCH, EnrichmentOutcome.FAILED)
                    }
                    else retry(lease, "IMPORT_UNAVAILABLE", null)
                }
                is Either.Right -> if (store.importCompleted(lease.id)) workspace.remove(archive)
            }
        }
    }

    private suspend fun download(lease: BatchLease): Either<DownloadFailure, SavedTaxonObservationsEnrichmentArchive> {
        val key = checkNotNull(lease.key)
        return when (val metadata = gbif.poll(key)) {
            is Either.Left -> metadata
            is Either.Right -> {
                val latest = metadata.value
                val url = latest.downloadLink ?: lease.downloadLink
                if (url.isNullOrBlank() || latest.status != "SUCCEEDED") Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE))
                else gbif.download(url, workspace.target(lease), latest.sizeBytes ?: lease.sizeBytes)
            }
        }
    }

    private suspend fun handleFailure(lease: BatchLease, error: DownloadFailure) {
        when (error.problem) {
            DownloadProblem.OVERSIZE -> store.holdArchive(lease, EnrichmentReason.LIMIT, EnrichmentOutcome.OVERSIZE)
            DownloadProblem.INVALID_ARCHIVE -> retry(lease, "INVALID_ARCHIVE", error.retryAfter)
            DownloadProblem.MISSING_ACCOUNT, DownloadProblem.QUOTA, DownloadProblem.REFUSED, DownloadProblem.UNCERTAIN,
            DownloadProblem.UNAVAILABLE -> retry(lease, "ARCHIVE_UNAVAILABLE", error.retryAfter)
        }
    }

    private suspend fun retry(lease: BatchLease, error: String, retryAfter: Duration?) {
        if (lease.attempts >= 3) {
            store.holdArchive(lease, EnrichmentReason.IMPORT_FAILURE, EnrichmentOutcome.FAILED)
            log.atWarn {
                message = "GBIF enrichment batch import failed after retries"
                fields(LogFields.ERROR_TYPE to error)
            }
            return
        }
        val delay = Duration.ofMinutes(listOf(1L, 5L, 15L)[lease.attempts]).coerceAtLeast(retryAfter ?: Duration.ZERO)
        store.defer(lease, BatchState.IMPORTING, delay, error, lease.attempts + 1)
    }
}
