package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

internal interface FindObservationPort {
    suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?>
    suspend fun findByTaxonId(taxonId: String): Either<WorkflowError, List<Observation>>

    /** The observations of several taxa in one query. */
    suspend fun findByTaxonIds(taxonIds: Collection<String>): Either<WorkflowError, List<Observation>>

    /** Observations by id; unknown ids are absent from the result. */
    suspend fun findByIds(ids: Collection<Long>): Either<WorkflowError, List<Observation>>
}
