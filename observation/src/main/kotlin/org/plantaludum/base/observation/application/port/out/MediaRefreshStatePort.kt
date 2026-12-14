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
    suspend fun find(taxonId: String): Either<WorkflowError, RefreshAttempt?>

    /** The last attempt of each taxon of [taxonIds] that has one, read in one query. */
    suspend fun findAll(taxonIds: Collection<String>): Either<WorkflowError, Map<String, RefreshAttempt>>

    suspend fun record(
        taxonId: String,
        at: Instant,
        outcome: RefreshOutcome,
        observationsAdded: Int,
        mediaRefreshed: Int,
    ): Either<WorkflowError, Unit>
}
