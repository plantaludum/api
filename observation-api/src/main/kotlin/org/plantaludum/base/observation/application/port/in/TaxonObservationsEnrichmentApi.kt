package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

const val QUIZ_CREATED_TRIGGER = "QUIZ_CREATED"
const val QUIZ_EDITED_TRIGGER = "QUIZ_EDITED"

/** [sourceId] identifies the thing that asked, within its [triggerType]; the pair is the idempotency key. */
data class TaxonObservationsEnrichmentCommand(
    val sourceId: String,
    val taxonIds: List<String>,
    val triggerType: String = QUIZ_CREATED_TRIGGER,
)

data class TaxonObservationsEnrichmentAcceptedEvent(val sourceId: String, val triggerType: String = QUIZ_CREATED_TRIGGER)

interface TaxonObservationsEnrichmentApi {
    /** An acknowledgment means the receipt and resulting jobs are durable, including on redelivery. */
    suspend fun accept(command: TaxonObservationsEnrichmentCommand): Either<ApplicationError, TaxonObservationsEnrichmentAcceptedEvent>
}
