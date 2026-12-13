package org.plantaludum.base.observation.adapter.out.module

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

internal class TaxonResolutionAdapter : TaxonResolutionPort {
    override suspend fun speciesOf(taxonIds: Collection<String>): Either<WorkflowError, Map<String, String?>> {
        if (taxonIds.isEmpty()) return Either.Right(emptyMap())
        return try {
            ModuleApiRegistry.require(TaxonApi::class)
                .resolveObservationTaxa(ResolveObservationTaxaQuery(taxonIds.distinct()))
                .map { it.speciesByTaxon }
                .mapLeft { ServerError(it.message) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            ServerError(ex.message ?: "Taxon resolution failed").left()
        }
    }
}
