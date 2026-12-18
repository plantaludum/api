package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

internal fun interface QuizTaxonsObservationsEnrichmentPort {
    suspend fun accept(quizId: String, taxonIds: List<String>): Either<ApplicationError, String>
}
