package org.plantaludum.base.taxon.adapter.out.module

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDto
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

internal class ObservationMediaAdapter : TaxonMediaPort {
    override suspend fun searchPreviews(taxonIds: List<TaxonId>, requesterKey: String): Either<WorkflowError, Map<String, TaxonPreviewDto>> =
        try {
            ModuleApiRegistry.require(ObservationApi::class)
                .getSearchPreviews(GetSearchPreviewsQuery(taxonIds = taxonIds.map { it.value }, requesterKey = requesterKey))
                .map { it.byTaxon }
                .mapLeft { ServerError(it.message) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            ServerError(ex.message ?: "Preview lookup failed").left()
        }
}
