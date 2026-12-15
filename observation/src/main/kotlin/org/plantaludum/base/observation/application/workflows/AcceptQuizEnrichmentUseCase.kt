package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.EnrichQuizSpeciesCommand
import org.plantaludum.base.observation.application.port.`in`.QuizEnrichmentAcceptedEvent
import org.plantaludum.base.observation.application.port.`in`.QuizEnrichmentApi
import org.plantaludum.base.observation.application.port.out.EnrichmentStorePort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate

internal class AcceptQuizEnrichmentUseCase(
    private val store: EnrichmentStorePort,
    private val taxa: TaxonResolutionPort,
    private val observationThreshold: Int,
) : QuizEnrichmentApi {
    private val log by LoggerDelegate()

    override suspend fun accept(command: EnrichQuizSpeciesCommand): Either<ApplicationError, QuizEnrichmentAcceptedEvent> =
        either {
            val receipt = QuizEnrichmentAcceptedEvent(command.quizId)
            if (store.hasReceipt(command.quizId).mapLeft { unavailable() }.bind()) return@either receipt
            val requested = command.taxonIds.distinct().sorted()
            val resolved = taxa.speciesOf(requested).mapLeft { unavailable() }.bind()
            val missing = requested.filterNot(resolved::containsKey)
            if (missing.isNotEmpty()) log.info("Unresolved quiz enrichment taxon keys: {}", missing.size)
            val speciesIds = requested.filter { resolved[it] == it }
            store.accept(command.quizId, speciesIds, observationThreshold).mapLeft { unavailable() }.bind()
            receipt
        }

    private fun unavailable() = ApplicationError.Unexpected(message = "Quiz enrichment receipt is temporarily unavailable")
}
