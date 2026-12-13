package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.GbifDownloadRequestedEvent
import org.plantaludum.base.observation.application.port.`in`.GbifDownloadSavedEvent
import org.plantaludum.base.observation.application.port.`in`.GbifDownloadStatusEvent
import org.plantaludum.base.observation.application.port.`in`.GbifOccurrencesCountedEvent
import org.plantaludum.base.observation.application.port.`in`.GetGbifDownloadQuery
import org.plantaludum.base.observation.application.port.`in`.RequestGbifDownloadCommand
import org.plantaludum.base.observation.application.port.`in`.SaveGbifDownloadCommand
import org.plantaludum.base.observation.application.port.out.GbifDownloadPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.common.application.error.ApplicationError
import java.nio.file.Path

/**
 * The GBIF download of the configured occurrences: count, request, follow-up, save. The live count
 * is checked before every request, so that a filter that selects far more than expected (another
 * dataset, a wrong root) never starts a huge download unless the operator forces it.
 */
internal class GbifDownloadUseCase(
  private val downloads: GbifDownloadPort,
  private val filter: GbifOccurrenceFilter,
  private val maxRecords: Long,
) {
  suspend fun count(): Either<ApplicationError, GbifOccurrencesCountedEvent> =
    downloads.count(filter).mapLeft { it.toApplicationError() }
      .map { GbifOccurrencesCountedEvent(count = it, maxRecords = maxRecords, predicate = downloads.predicate(filter)) }

  suspend fun request(command: RequestGbifDownloadCommand): Either<ApplicationError, GbifDownloadRequestedEvent> = either {
    val count = downloads.count(filter).mapLeft { it.toApplicationError() }.bind()
    if (count > maxRecords && !command.force) {
      raise(
        ApplicationError.Validation(
          message = "$count occurrences match, above the configured maximum of $maxRecords " +
            "(observation.ingest.gbif.max-records); check the filter or force the request",
        ),
      )
    }
    val key = downloads.request(filter).mapLeft { it.toApplicationError() }.bind()
    GbifDownloadRequestedEvent(key = key, count = count)
  }

  suspend fun status(query: GetGbifDownloadQuery): Either<ApplicationError, GbifDownloadStatusEvent> =
    downloads.status(query.key).mapLeft { it.toApplicationError() }.map {
      GbifDownloadStatusEvent(it.key, it.status, it.totalRecords, it.sizeBytes, it.downloadLink, it.doi)
    }

  suspend fun save(command: SaveGbifDownloadCommand): Either<ApplicationError, GbifDownloadSavedEvent> = either {
    val status = downloads.status(command.key).mapLeft { it.toApplicationError() }.bind()
    if (status.status != SUCCEEDED) raise(ApplicationError.Validation(message = "Download ${command.key} is ${status.status}, not $SUCCEEDED"))
    val link = status.downloadLink ?: raise(ApplicationError.Unexpected(message = "Download ${command.key} has no download link"))
    val target = Path.of(command.outDirectory, "${command.key}.zip")
    val size = downloads.save(link, target).mapLeft { it.toApplicationError() }.bind()
    GbifDownloadSavedEvent(path = target.toString(), sizeBytes = size)
  }

  companion object {
    const val SUCCEEDED = "SUCCEEDED"
  }
}
