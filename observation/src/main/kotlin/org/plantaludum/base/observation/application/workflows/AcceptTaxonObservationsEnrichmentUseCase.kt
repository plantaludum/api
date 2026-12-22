package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentAcceptedEvent
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentRequestStorePort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger

internal class AcceptTaxonObservationsEnrichmentUseCase(
    private val store: TaxonObservationsEnrichmentRequestStorePort,
    private val taxa: TaxonResolutionPort,
    private val observationThreshold: Int,
) : TaxonObservationsEnrichmentApi {
    private val log = structuredLogger(AcceptTaxonObservationsEnrichmentUseCase::class)

    override suspend fun accept(command: TaxonObservationsEnrichmentCommand): Either<ApplicationError, TaxonObservationsEnrichmentAcceptedEvent> =
        either {
            val receipt = TaxonObservationsEnrichmentAcceptedEvent(command.sourceId, command.triggerType)
            if (store.hasReceipt(command.sourceId, command.triggerType).mapLeft { unavailable() }.bind()) return@either receipt
            val requested = command.taxonIds.distinct().sorted()
            val resolved = taxa.speciesOf(requested).mapLeft { unavailable() }.bind()
            val missing = requested.filterNot(resolved::containsKey)
            if (missing.isNotEmpty()) {
                log.atInfo {
                    message = "Enrichment request holds unresolved taxon keys"
                    fields("unresolved" to missing.size)
                }
            }
            val speciesIds = requested.filter { resolved[it] == it }
            store.accept(command.sourceId, speciesIds, observationThreshold, command.triggerType).mapLeft { unavailable() }.bind()
            receipt
        }

    private fun unavailable() = ApplicationError.Unexpected(message = "Quiz enrichment receipt is temporarily unavailable")
}
