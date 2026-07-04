package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

/**
 * Persists a freshly-ingested batch of observations (one GBIF ACL call ->
 * many observations, unlike taxon's single-aggregate `TaxonEventPort`), and
 * returns them with DB-generated ids filled in.
 */
internal interface ObservationEventPort {
    suspend fun saveAll(observations: List<Observation>): Either<WorkflowError, List<Observation>>
}
