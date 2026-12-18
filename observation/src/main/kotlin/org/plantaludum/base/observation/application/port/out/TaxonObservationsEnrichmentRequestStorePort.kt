package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

internal interface TaxonObservationsEnrichmentRequestStorePort {
    suspend fun hasReceipt(quizId: String): Either<WorkflowError, Boolean>
    suspend fun accept(quizId: String, speciesIds: List<String>, observationThreshold: Int): Either<WorkflowError, Unit>
}
