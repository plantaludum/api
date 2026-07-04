package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.ImagesRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate

/**
 * Read-through cache: serves what's already stored, and tops it up from GBIF
 * first if the cache doesn't have enough reusable images yet. The top-up call
 * is best-effort — if GBIF is unavailable, this still returns whatever is
 * already cached (even if that's fewer than requested, or empty) rather than
 * failing the whole query; only a failure reading our own cache is a hard
 * error.
 */
internal class GetImagesForTaxonUseCase(
  private val findMediaPort: FindMediaPort,
  private val ingestObservationsForTaxonUseCase: IngestObservationsForTaxonUseCase,
) {
  private val log by LoggerDelegate()

  suspend fun execute(query: GetImagesForTaxonQuery): Either<ApplicationError, ImagesRetrievedEvent> =
    either {
      val cached = findMediaPort.findImagesByTaxonId(query.taxonId, query.limit, MediaReusePolicy.REUSABLE_ONLY)
        .mapLeft { it.toApplicationError() }.bind()

      val images = if (cached.size >= query.limit) {
        cached
      } else {
        val topUp = ingestObservationsForTaxonUseCase.execute(
          IngestObservationsForTaxonCommand(taxonId = query.taxonId, limit = query.limit)
        )
        topUp.onLeft { log.warn("GBIF top-up failed for taxonId=${query.taxonId}, serving cached images only: $it") }

        if (topUp.isRight()) {
          findMediaPort.findImagesByTaxonId(query.taxonId, query.limit, MediaReusePolicy.REUSABLE_ONLY)
            .mapLeft { it.toApplicationError() }.bind()
        } else {
          cached
        }
      }

      ImagesRetrievedEvent(taxonId = query.taxonId, images = images.map { it.toDtoOut() })
    }

  private fun MediaItem.toDtoOut(): MediaDtoOut = MediaDtoOut(
    url = url.value,
    type = type.name,
    title = title,
    attributionText = attributionText(),
    licenseType = license.type.name,
    allowsReuse = license.allowsReuse(),
  )
}
