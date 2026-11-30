package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/**
 * Last vernacular-lookup attempt per taxon, stored on the taxon aggregate's own row (no join, no
 * extra aggregate). Only [RefreshAttempt]'s shape is shared with other contexts.
 */
internal interface TaxonEnrichmentStatePort {
    suspend fun find(taxonId: Long): Either<WorkflowError, RefreshAttempt?>

    suspend fun record(taxonId: Long, at: Instant, outcome: RefreshOutcome): Either<WorkflowError, Unit>
}
