package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

/**
 * The real GBIF ACL, outbound to the GBIF Occurrence API. [taxonId] is a Catalogue of Life id,
 * which GBIF reads only together with the Catalogue of Life `checklistKey`.
 */
internal interface GbifOccurrenceClientPort {
    suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int = 0): Either<WorkflowError, List<Observation>>
    suspend fun fetchEnrichmentPage(taxonId: String, limit: Int, offset: Int): Either<DownloadFailure, RawOccurrencePage> =
        Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE))
}
