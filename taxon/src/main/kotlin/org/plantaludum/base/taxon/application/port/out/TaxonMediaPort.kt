package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDto
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.workflow.WorkflowError

/**
 * Previews of the taxa of a search page, read through `observation-api`. The call never waits for
 * GBIF; it may queue a background fill for a taxon without an image, on behalf of [requesterKey].
 */
internal interface TaxonMediaPort {
    suspend fun searchPreviews(taxonIds: List<TaxonId>, requesterKey: String): Either<WorkflowError, Map<String, TaxonPreviewDto>>
}
