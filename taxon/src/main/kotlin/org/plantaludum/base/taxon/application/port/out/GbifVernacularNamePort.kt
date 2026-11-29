package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/**
 * Outbound lookup of a taxon's French vernacular name in GBIF. Kept as a port so the workflow
 * depends on the capability rather than on the GBIF SDK, and so the enrichment can be faked in
 * workflow tests.
 */
internal interface GbifVernacularNamePort {
    /**
     * Best-effort lookup of the preferred French (`fra`) vernacular name of a name usage.
     * Returns `null` when GBIF knows no French name for [usageKey]; infrastructure failures are
     * raised as [WorkflowError] so the caller can degrade to "no name" instead of failing.
     */
    suspend fun findPreferredFrenchName(usageKey: Long): Either<WorkflowError, String?>
}
