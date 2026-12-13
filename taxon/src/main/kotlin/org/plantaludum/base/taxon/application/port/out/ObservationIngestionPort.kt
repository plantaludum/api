package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.workflow.WorkflowError

/**
 * Triggers `observation`'s best-effort pre-warm of a few observations for a newly-registered
 * taxon, so the quiz has images to show immediately rather than waiting for a later fill.
 * Cross-module call to `observation-api`, resolved via `ModuleApiRegistry` in the
 * `adapter.out.module` implementation.
 */
internal interface ObservationIngestionPort {
    suspend fun ingestSampleObservations(taxonId: TaxonId, limit: Int = 10): Either<WorkflowError, Int>
}
