package org.plantaludum.base.taxon.adapter.out.module

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

internal class ObservationIngestionAdapter : ObservationIngestionPort {
    override suspend fun ingestSampleObservations(taxonId: TaxonId, limit: Int): Either<WorkflowError, Int> =
        try {
            ModuleApiRegistry.require(ObservationApi::class)
                .ingestObservationsForTaxon(IngestObservationsForTaxonCommand(taxonId = taxonId.value, limit = limit))
                .map { it.ingestedCount }
                .mapLeft { ServerError(it.message) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            ServerError(ex.message ?: "Observation ingestion trigger failed").left()
        }
}
