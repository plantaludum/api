package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindTaxonPhotosPort {
    /**
     * One page of the stored observations of [taxonId] that carry a reusable image, with their
     * total: the most recent observation date first, then the highest id, so that two reads of
     * unchanged data give the same order. An observation belongs to a taxon as its exact taxon or
     * as its species. A taxon without such an observation, or an id that no taxon has, gives an
     * empty page.
     */
    suspend fun findDisplayablePage(taxonId: String, page: PageQuery): Either<WorkflowError, PagedResult<Observation>>
}
