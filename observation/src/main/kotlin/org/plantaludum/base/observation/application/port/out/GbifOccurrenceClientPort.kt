package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

/**
 * The real GBIF ACL, outbound to the GBIF Occurrence API. [taxonId] doubles as
 * the GBIF usage key GBIF's occurrence search needs — GBIF is Plantaludum's
 * reference taxonomy, so a taxon's own id already IS its GBIF usage key, no
 * separate value to pass or resolve.
 */
internal interface GbifOccurrenceClientPort {
    suspend fun fetchObservations(taxonId: Long, limit: Int, offset: Int = 0): Either<WorkflowError, List<Observation>>
}
