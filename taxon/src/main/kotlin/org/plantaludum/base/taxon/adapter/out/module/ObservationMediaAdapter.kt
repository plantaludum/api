package org.plantaludum.base.taxon.adapter.out.module

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

internal class ObservationMediaAdapter : TaxonMediaPort {
    override suspend fun cachedImagesFor(taxonIds: List<TaxonId>, perTaxon: Int): Either<WorkflowError, Map<String, List<MediaDtoOut>>> =
        try {
            ModuleApiRegistry.require(ObservationApi::class)
                .getCachedImagesForTaxa(GetCachedImagesForTaxaQuery(taxonIds = taxonIds.map { it.value }, perTaxon = perTaxon))
                .map { it.byTaxon }
                .mapLeft { ServerError(it.message) }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            ServerError(ex.message ?: "Cached image lookup failed").left()
        }
}
