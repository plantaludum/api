package org.plantaludum.base.quiz.adapter.out.module

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.context.ModuleApiRegistry

internal class QuizTaxonsObservationsEnrichmentAdapter : QuizTaxonsObservationsEnrichmentPort {
    override suspend fun accept(
        sourceId: String,
        triggerType: String,
        taxonIds: List<String>,
    ): Either<ApplicationError, String> {
        val api = try {
            ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class)
        } catch (_: IllegalStateException) {
            return Either.Left(ApplicationError.Unexpected(message = "Quiz enrichment receiver is unavailable"))
        }
        return api.accept(TaxonObservationsEnrichmentCommand(sourceId, taxonIds, triggerType)).map { it.sourceId }
    }
}
