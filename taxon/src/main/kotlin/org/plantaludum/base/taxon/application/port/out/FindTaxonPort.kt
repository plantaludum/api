package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.common.workflow.WorkflowError

internal interface FindTaxonPort {
    suspend fun findById(id: Long): Either<WorkflowError, Taxon?>
    suspend fun findByGbifUsageKey(usageKey: Long): Either<WorkflowError, Taxon?>
}
