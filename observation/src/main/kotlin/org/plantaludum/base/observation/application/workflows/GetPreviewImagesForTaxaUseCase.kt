package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.mappers.toDtoOut
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.PreviewImagesRetrievedEvent
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.common.application.error.ApplicationError

/**
 * Cache-only batch preview lookup: one reusable image per taxon, in a single query, with no GBIF
 * top-up. Feeds listing decorators that must stay cheap and independent of GBIF availability.
 */
internal class GetPreviewImagesForTaxaUseCase(
  private val findMediaPort: FindMediaPort,
) {
  suspend fun execute(query: GetPreviewImagesForTaxaQuery): Either<ApplicationError, PreviewImagesRetrievedEvent> =
    findMediaPort.findFirstImageByTaxonIds(query.taxonIds, MediaReusePolicy.REUSABLE_ONLY)
      .mapLeft { it.toApplicationError() }
      .map { previews -> PreviewImagesRetrievedEvent(previews.mapValues { (_, item) -> item.toDtoOut() }) }
}
