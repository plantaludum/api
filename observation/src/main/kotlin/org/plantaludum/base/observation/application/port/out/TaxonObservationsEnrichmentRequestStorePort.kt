package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.QUIZ_CREATED_TRIGGER
import org.plantaludum.common.workflow.WorkflowError

internal interface TaxonObservationsEnrichmentRequestStorePort {
    suspend fun hasReceipt(sourceId: String, triggerType: String = QUIZ_CREATED_TRIGGER): Either<WorkflowError, Boolean>
    suspend fun accept(
        sourceId: String, speciesIds: List<String>, observationThreshold: Int, triggerType: String = QUIZ_CREATED_TRIGGER,
    ): Either<WorkflowError, Unit>
}
