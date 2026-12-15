package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

data class EnrichQuizSpeciesCommand(val quizId: String, val taxonIds: List<String>)

data class QuizEnrichmentAcceptedEvent(val quizId: String)

interface QuizEnrichmentApi {
    /** An acknowledgment means the receipt and resulting jobs are durable, including on redelivery. */
    suspend fun accept(command: EnrichQuizSpeciesCommand): Either<ApplicationError, QuizEnrichmentAcceptedEvent>
}
