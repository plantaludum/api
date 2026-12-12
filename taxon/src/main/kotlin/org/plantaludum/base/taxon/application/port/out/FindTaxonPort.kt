package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindTaxonPort {
    suspend fun findById(id: Long): Either<WorkflowError, Taxon?>
    suspend fun findByIds(ids: List<Long>): Either<WorkflowError, List<Taxon>>

    /** Taxa whose canonical or French name contains the term, ignoring case and accents. */
    suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>>
}
