package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

/**
 * Reads of the observation cache. Every read for a taxon is bounded: a common species can hold
 * tens of thousands of observations, so no method loads all observations of a taxon.
 */
internal interface FindObservationPort {
    suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?>

    /** Observations by GBIF id; unknown ids are absent from the result. */
    suspend fun findByGbifIds(gbifIds: Collection<Long>): Either<WorkflowError, List<Observation>>

    /** Observations by id; unknown ids are absent from the result. */
    suspend fun findByIds(ids: Collection<Long>): Either<WorkflowError, List<Observation>>

    /**
     * At most [perTaxon] observations per requested taxon that carry an image allowed by [reuse],
     * by ascending id. An observation belongs to a taxon as its exact taxon or as its species.
     * A taxon without such an observation maps to an empty list.
     */
    suspend fun findDisplayCandidates(
        taxonIds: Collection<String>,
        perTaxon: Int,
        reuse: MediaReusePolicy = MediaReusePolicy.REUSABLE_ONLY,
    ): Either<WorkflowError, Map<String, List<Observation>>>

    /** Number of cached observations of [taxonId], as exact taxon or as species. */
    suspend fun countByTaxonId(taxonId: String): Either<WorkflowError, Int>
}
