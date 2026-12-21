package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.mappers.toSpeciesObservationDtoOut
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.PhotosDrawnEvent
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.common.application.error.ApplicationError

/**
 * The photos of one game: a random draw in the cache, the photos already seen last. The use case
 * has no GBIF port and no write port, so a game never waits for GBIF and what a player has seen is
 * never stored.
 */
internal class DrawPhotosForTaxaUseCase(
  private val findObservationPort: FindObservationPort,
) {
  suspend fun execute(query: DrawPhotosForTaxaQuery): Either<ApplicationError, PhotosDrawnEvent> {
    val taxonIds = query.taxonIds.distinct()
    if (taxonIds.isEmpty() || query.perTaxon <= 0) return Either.Right(PhotosDrawnEvent(taxonIds.associateWith { emptyList() }))
    return findObservationPort.drawDisplayCandidates(taxonIds, query.perTaxon, query.seen.filterKeys { it in taxonIds })
      .mapLeft { it.toApplicationError() }
      .map { byTaxon ->
        PhotosDrawnEvent(taxonIds.associateWith { taxonId -> byTaxon[taxonId].orEmpty().mapNotNull { it.toSpeciesObservationDtoOut() } })
      }
  }
}
