package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

/** Live count of the occurrences the configured GBIF download would contain (no download made). */
data object CountGbifOccurrencesQuery : Query

data class GbifOccurrencesCountedEvent(
    val count: Long,
    val maxRecords: Long,
    val predicate: String,
) : AppEvent()

/**
 * Asks GBIF for a `DWCA` download of the configured occurrences. The live count is checked first:
 * above the configured maximum the request is refused unless [force].
 */
data class RequestGbifDownloadCommand(val force: Boolean = false) : Command

data class GbifDownloadRequestedEvent(val key: String, val count: Long) : AppEvent()

data class GetGbifDownloadQuery(val key: String) : Query

/** Status of a GBIF download as GBIF reports it (`PREPARING`, `RUNNING`, `SUCCEEDED`, `FAILED`...). */
data class GbifDownloadStatusEvent(
    val key: String,
    val status: String,
    val totalRecords: Long?,
    val sizeBytes: Long?,
    val downloadLink: String?,
    val doi: String?,
) : AppEvent()

/** Streams the archive of a succeeded download to [outDirectory]; the file appears complete or not at all. */
data class SaveGbifDownloadCommand(val key: String, val outDirectory: String) : Command

data class GbifDownloadSavedEvent(val path: String, val sizeBytes: Long) : AppEvent()

/**
 * Imports a GBIF `DWCA` archive (zip) already on disk. [limit] stops after that many occurrences
 * staged, for a test on a real archive; [dryRun] reads and counts without writing.
 */
data class ImportDwcaCommand(
    val zipPath: String,
    val limit: Int? = null,
    val dryRun: Boolean = false,
) : Command

data class DwcaImportCounters(
    val occurrenceLines: Long,
    val mediaLines: Long,
    val occurrencesSkipped: Map<String, Long>,
    val mediaSkipped: Map<String, Long>,
    val observationsInserted: Long = 0,
    val observationsUpdated: Long = 0,
    val mediaWritten: Long = 0,
    /** Observations attached to their exact taxon only, because the referential has no species above it. */
    val withoutSpecies: Long = 0,
    val durationMillis: Long = 0,
    val dryRun: Boolean = false,
)

data class DwcaImportedEvent(val counters: DwcaImportCounters) : AppEvent()

/**
 * Bulk ingestion of GBIF occurrences into the observation cache (FR-005): the download request and
 * follow-up, then the streaming import of a `DWCA` archive.
 */
interface ObservationImportApi {
    suspend fun countGbifOccurrences(query: CountGbifOccurrencesQuery): Either<ApplicationError, GbifOccurrencesCountedEvent>
    suspend fun requestGbifDownload(command: RequestGbifDownloadCommand): Either<ApplicationError, GbifDownloadRequestedEvent>
    suspend fun getGbifDownload(query: GetGbifDownloadQuery): Either<ApplicationError, GbifDownloadStatusEvent>
    suspend fun saveGbifDownload(command: SaveGbifDownloadCommand): Either<ApplicationError, GbifDownloadSavedEvent>
    suspend fun importDwca(command: ImportDwcaCommand): Either<ApplicationError, DwcaImportedEvent>
}
