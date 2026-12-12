package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.mappers.toDtoOut
import org.plantaludum.base.observation.application.port.`in`.CachedImagesRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.domain.displayImage
import org.plantaludum.base.observation.domain.selectForDisplay
import org.plantaludum.common.application.error.ApplicationError

/**
 * Cache-only batch lookup of the images a taxon search card shows. It reuses the quiz detail
 * selection ([selectForDisplay] without pinned observations), so a species shows the same images
 * in the search and in a quiz detail. The use case has no GBIF port and no write port, which keeps
 * the search independent of GBIF by construction.
 */
internal class GetCachedImagesForTaxaUseCase(
  private val findObservationPort: FindObservationPort,
) {
  suspend fun execute(query: GetCachedImagesForTaxaQuery): Either<ApplicationError, CachedImagesRetrievedEvent> {
    val taxonIds = query.taxonIds.distinct()
    if (taxonIds.isEmpty() || query.perTaxon <= 0) return Either.Right(CachedImagesRetrievedEvent(emptyMap()))
    return findObservationPort.findByTaxonIds(taxonIds)
      .mapLeft { it.toApplicationError() }
      .map { observations ->
        val byTaxon = observations.groupBy { it.taxonId.value }
        val images = taxonIds.associateWith { taxonId ->
          selectForDisplay(taxonId, emptyList(), emptyMap(), byTaxon[taxonId].orEmpty(), query.perTaxon)
            .mapNotNull { it.displayImage()?.toDtoOut() }
        }
        CachedImagesRetrievedEvent(images.filterValues { it.isNotEmpty() })
      }
  }
}
