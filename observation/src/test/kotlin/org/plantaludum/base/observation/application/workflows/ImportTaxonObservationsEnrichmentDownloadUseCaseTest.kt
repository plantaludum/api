package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.DwcaLine
import org.plantaludum.base.observation.application.port.out.DwcaMultimediaRow
import org.plantaludum.base.observation.application.port.out.DwcaOccurrenceRow
import org.plantaludum.base.observation.application.port.out.DwcaSourcePort
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentArchiveWorkspacePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDwcaSourcePort
import org.plantaludum.base.observation.application.port.out.SavedTaxonObservationsEnrichmentArchive
import org.plantaludum.base.observation.application.port.out.UnpackedTaxonObservationsEnrichmentArchive
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.nio.file.Path
import java.time.Duration
import java.util.UUID

class ImportTaxonObservationsEnrichmentDownloadUseCaseTest {
    private class Workspace(var existing: SavedTaxonObservationsEnrichmentArchive? = null) : TaxonObservationsEnrichmentArchiveWorkspacePort {
        override fun target(lease: BatchLease): Path = Path.of("/tmp/quiz-test/${lease.id}/${lease.token}/download.zip")
        override suspend fun find(lease: BatchLease) = existing
        override suspend fun remove(archive: SavedTaxonObservationsEnrichmentArchive) = Unit
        override suspend fun purge(mayRemove: suspend (UUID, Boolean) -> Boolean) = Unit
    }

    private class Unpack(val answer: Either<DownloadFailure, UnpackedTaxonObservationsEnrichmentArchive>) : TaxonObservationsEnrichmentDwcaSourcePort {
        override fun unpack(zip: Path, maxRows: Long) = answer
        override fun readEnrichmentOccurrences(archive: UnpackedTaxonObservationsEnrichmentArchive, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean): Either<WorkflowError, Unit> = Either.Right(Unit)
        override fun readEnrichmentMultimedia(archive: UnpackedTaxonObservationsEnrichmentArchive, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean): Either<WorkflowError, Unit> = Either.Right(Unit)
    }

    private var loadResult: Either<WorkflowError, Unit>? = null

    private val unusedImporter = ImportDwcaUseCase(
        object : DwcaSourcePort {
            override fun readOccurrences(zipPath: String, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean): Either<WorkflowError, Unit> = error("unused")
            override fun readMultimedia(zipPath: String, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean): Either<WorkflowError, Unit> = error("unused")
        },
        object : ObservationBulkLoadPort {
            override suspend fun <T> load(block: suspend (org.plantaludum.base.observation.application.port.out.ObservationLoadSession) -> Either<WorkflowError, T>): Either<WorkflowError, T> {
                @Suppress("UNCHECKED_CAST")
                return loadResult as Either<WorkflowError, T>? ?: error("unused")
            }
        },
        FakeTaxonResolutionPort(),
    )

    private fun run(lease: BatchLease, gbif: ScriptedGbif, workspace: Workspace, unpack: Either<DownloadFailure, UnpackedTaxonObservationsEnrichmentArchive>): RecordingBatchStore {
        val store = RecordingBatchStore(toImport = lease)
        runBlocking { ImportTaxonObservationsEnrichmentDownloadUseCase(store, gbif, workspace, Unpack(unpack), unusedImporter, QUIZ_FILTER, 3_000_000).processNext() }
        return store
    }

    private fun importing(zip: String? = null, attempts: Int = 0) =
        batchLease(BatchState.IMPORTING, key = "KEY", attempts = attempts).copy(zipSha256 = zip)

    private val saved = SavedTaxonObservationsEnrichmentArchive(Path.of("/tmp/quiz-test/x/download.zip"), "new-sha")
    private val link = GbifDownloadStatus("KEY", "SUCCEEDED", 10, 1_000, "https://api.gbif.org/v1/occurrence/download/request/KEY.zip", "10.15468/x")

    @Test
    fun `a lost archive is read again under the same key and never requested again`() {
        val gbif = ScriptedGbif().apply { pollResult = Either.Right(link); downloadResult = Either.Right(saved) }
        run(importing(), gbif, Workspace(), Either.Left(DownloadFailure(DownloadProblem.OVERSIZE)))
        assertThat(gbif.polled).isEqualTo("KEY")
        assertThat(gbif.downloads).isEqualTo(listOf(link.downloadLink!! to 1_000L))
        assertThat(gbif.submits).isEqualTo(0)
    }

    @Test
    fun `an archive whose fingerprint differs from the stored one is held, not imported`() {
        val gbif = ScriptedGbif().apply { pollResult = Either.Right(link); downloadResult = Either.Right(saved) }
        val store = run(importing(zip = "old-sha"), gbif, Workspace(), Either.Left(DownloadFailure(DownloadProblem.INVALID_ARCHIVE)))
        assertThat(store.calls).isEqualTo(listOf(StoreCall.Hold(EnrichmentReason.ARCHIVE_MISMATCH, EnrichmentOutcome.FAILED)))
    }

    @Test
    fun `an actual excess is held with the key and diagnosis, without a new request`() {
        val gbif = ScriptedGbif()
        val store = run(importing(zip = "new-sha"), gbif, Workspace(saved.copy()), Either.Left(DownloadFailure(DownloadProblem.OVERSIZE)))
        assertThat(store.calls).isEqualTo(listOf(StoreCall.Hold(EnrichmentReason.LIMIT, EnrichmentOutcome.OVERSIZE)))
        assertThat(gbif.submits).isEqualTo(0)
    }

    @Test
    fun `a full disk or an unreachable archive is retried at 1, 5 and 15 minutes and then held`() {
        val gbif = ScriptedGbif().apply { pollResult = Either.Right(link); downloadResult = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE)) }
        val delays = (0..2).map { attempt ->
            (run(importing(attempts = attempt), gbif, Workspace(), Either.Right(UnpackedTaxonObservationsEnrichmentArchive(saved.path, null))).calls.single() as StoreCall.Defer).delay
        }
        assertThat(delays).isEqualTo(listOf(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15)))
        assertThat(run(importing(attempts = 3), gbif, Workspace(), Either.Right(UnpackedTaxonObservationsEnrichmentArchive(saved.path, null))).calls)
            .isEqualTo(listOf(StoreCall.Hold(EnrichmentReason.IMPORT_FAILURE, EnrichmentOutcome.FAILED)))
    }

    @Test
    fun `a taxonomy mismatch holds the archive at once instead of retrying the import`() {
        loadResult = Either.Left(ServerError(ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH))
        val store = run(importing(zip = "new-sha"), ScriptedGbif(), Workspace(saved.copy()), Either.Right(UnpackedTaxonObservationsEnrichmentArchive(saved.path, null)))
        assertThat(store.calls).isEqualTo(listOf(StoreCall.Hold(EnrichmentReason.ARCHIVE_MISMATCH, EnrichmentOutcome.FAILED)))
    }
}
