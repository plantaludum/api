package org.plantaludum.base.quiz.adapter.out.module

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.EnrichQuizSpeciesCommand
import org.plantaludum.base.observation.application.port.`in`.QuizEnrichmentApi
import org.plantaludum.base.quiz.application.port.out.QuizEnrichmentPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.context.ModuleApiRegistry

internal class QuizEnrichmentAdapter : QuizEnrichmentPort {
    override suspend fun accept(quizId: String, taxonIds: List<String>): Either<ApplicationError, String> {
        val api = try {
            ModuleApiRegistry.require(QuizEnrichmentApi::class)
        } catch (_: IllegalStateException) {
            return Either.Left(ApplicationError.Unexpected(message = "Quiz enrichment receiver is unavailable"))
        }
        return api.accept(EnrichQuizSpeciesCommand(quizId, taxonIds)).map { it.quizId }
    }
}
