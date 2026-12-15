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

    /**
     * Updates already-persisted observations in place: each carries its existing id, so the row is
     * updated (never re-inserted) and its media rows are replaced. Observation ids stay stable —
     * `quiz_species_observation` references them.
     */
    suspend fun refreshAll(observations: List<Observation>): Either<WorkflowError, List<Observation>>

    suspend fun refreshIfUnchanged(before: Observation, after: Observation): Either<WorkflowError, Boolean>
}
