package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

internal fun interface QuizTaxonsObservationsEnrichmentPort {
    /** Returns the source id of the request accepted. */
    suspend fun accept(sourceId: String, triggerType: String, taxonIds: List<String>): Either<ApplicationError, String>
}
