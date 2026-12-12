package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.common.workflow.WorkflowError

/**
 * Cached images of several taxa, read through `observation-api` without any GBIF call. A taxon
 * without cached images is absent from the map.
 */
internal interface TaxonMediaPort {
    suspend fun cachedImagesFor(taxonIds: List<Long>, perTaxon: Int = 3): Either<WorkflowError, Map<Long, List<MediaDtoOut>>>
}
