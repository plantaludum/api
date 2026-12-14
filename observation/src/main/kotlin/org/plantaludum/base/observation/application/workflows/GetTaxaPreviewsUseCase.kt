package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsPort
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.MAX_PREVIEW_TAXA
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.TaxaPreviewsRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDtoOut
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.common.application.error.ApplicationError

/**
 * READY with a cached image, else PENDING while a fill is waiting or running, else UNAVAILABLE,
 * which also answers an id that no taxon has. It has no GBIF port and queues nothing.
 */
internal class GetTaxaPreviewsUseCase(
  private val findObservationPort: FindObservationPort,
  private val mediaFillPort: MediaFillPort,
) : GetTaxaPreviewsPort {

  override suspend fun getTaxaPreviews(query: GetTaxaPreviewsQuery): Either<ApplicationError, TaxaPreviewsRetrievedEvent> = either {
    val taxonIds = query.taxonIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    ensure(taxonIds.size in 1..MAX_PREVIEW_TAXA) {
      ApplicationError.Validation(message = "Between 1 and $MAX_PREVIEW_TAXA taxon ids are expected, got ${taxonIds.size}")
    }
    // The queue is read before the cache: a fill that ends between the two reads is then PENDING
    // and found by the next call, instead of UNAVAILABLE for good.
    val inFlight = taxonIds.filter(mediaFillPort::isInFlight).toSet()
    val images = findObservationPort.findPreviewImages(taxonIds).mapLeft { it.toApplicationError() }.bind()

    TaxaPreviewsRetrievedEvent(
      taxonIds.map { taxonId ->
        val image = images[taxonId]
        val status = when {
          image != null -> ObservationsAvailability.READY
          taxonId in inFlight -> ObservationsAvailability.PENDING
          else -> ObservationsAvailability.UNAVAILABLE
        }
        TaxonPreviewDtoOut(taxonId, status, image)
      },
    )
  }
}
