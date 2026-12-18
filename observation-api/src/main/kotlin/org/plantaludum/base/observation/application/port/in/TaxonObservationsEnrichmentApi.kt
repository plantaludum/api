package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

data class TaxonObservationsEnrichmentCommand(val quizId: String, val taxonIds: List<String>)

data class TaxonObservationsEnrichmentAcceptedEvent(val quizId: String)

interface TaxonObservationsEnrichmentApi {
    /** An acknowledgment means the receipt and resulting jobs are durable, including on redelivery. */
    suspend fun accept(command: TaxonObservationsEnrichmentCommand): Either<ApplicationError, TaxonObservationsEnrichmentAcceptedEvent>
}
