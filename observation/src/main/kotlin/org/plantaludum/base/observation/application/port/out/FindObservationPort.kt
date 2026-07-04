package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

internal interface FindObservationPort {
    suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?>
    suspend fun findByTaxonId(taxonId: Long): Either<WorkflowError, List<Observation>>
}
