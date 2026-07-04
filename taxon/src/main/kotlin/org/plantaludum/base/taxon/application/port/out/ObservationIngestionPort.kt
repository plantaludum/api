package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/**
 * Triggers `observation`'s best-effort pre-warm of a few observations for a
 * newly-registered taxon, so the quiz has images to show immediately rather
 * than waiting for the on-demand top-up on the first request. Cross-module
 * call to `observation-api`, resolved via `ModuleApiRegistry` in the
 * `adapter.out.module` implementation.
 *
 * Takes only [taxonId]: GBIF is Plantaludum's reference taxonomy, so a
 * taxon's own id already IS its GBIF usage key -- there is no separate value
 * to resolve or pass along.
 */
internal interface ObservationIngestionPort {
    suspend fun ingestSampleObservations(taxonId: Long, limit: Int = 10): Either<WorkflowError, Int>
}
