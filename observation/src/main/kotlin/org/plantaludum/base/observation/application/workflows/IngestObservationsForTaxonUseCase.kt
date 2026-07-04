package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationsIngestedEvent
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.common.application.error.ApplicationError

internal class IngestObservationsForTaxonUseCase(
  private val gbifOccurrenceClientPort: GbifOccurrenceClientPort,
  private val findObservationPort: FindObservationPort,
  private val observationEventPort: ObservationEventPort,
) {
  suspend fun execute(command: IngestObservationsForTaxonCommand): Either<ApplicationError, ObservationsIngestedEvent> =
    either {
      val fetched = gbifOccurrenceClientPort.fetchObservations(command.taxonId, command.limit)
        .mapLeft { it.toApplicationError() }.bind()

      // Dedup against what's already cached: the ACL has no way to filter server-side by
      // "not already known to us", so filter the fetched batch before persisting.
      val newOnes = fetched.filter { observation ->
        findObservationPort.findByGbifId(observation.gbifRef.gbifId).mapLeft { it.toApplicationError() }.bind() == null
      }

      val saved = observationEventPort.saveAll(newOnes).mapLeft { it.toApplicationError() }.bind()

      ObservationsIngestedEvent(taxonId = command.taxonId, ingestedCount = saved.size)
    }
}
