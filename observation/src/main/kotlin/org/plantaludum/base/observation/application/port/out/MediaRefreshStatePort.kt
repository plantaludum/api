package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/**
 * Persistence of the last media-refresh attempt per taxon, owned by the observation context (it
 * describes *our* media cache, not the taxon aggregate). Kept local so no schema is shared with the
 * taxon module; only the shape ([RefreshAttempt]) is common.
 */
internal interface MediaRefreshStatePort {
    suspend fun find(taxonId: Long): Either<WorkflowError, RefreshAttempt?>

    suspend fun record(
        taxonId: Long,
        at: Instant,
        outcome: RefreshOutcome,
        observationsAdded: Int,
        mediaRefreshed: Int,
    ): Either<WorkflowError, Unit>
}
