package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.out.TaxonEnrichmentStatePort
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.Timestamp
import java.time.Instant

/**
 * Targeted read/write of the two lookup-state columns on `taxon`. A narrow JdbcClient update is
 * used rather than loading and rewriting the aggregate: this state is operational metadata, and
 * an aggregate update would needlessly delete/reinsert the taxon's children.
 */
internal class TaxonEnrichmentStateAdapter(
    private val jdbcClient: JdbcClient,
) : TaxonEnrichmentStatePort {

    override suspend fun find(taxonId: Long): Either<WorkflowError, RefreshAttempt?> = withContextIO {
        either {
            workflowBoundary {
                jdbcClient.sql(
                    "select vernacular_lookup_at, vernacular_lookup_outcome from taxon where id = :taxonId"
                )
                    .param("taxonId", taxonId)
                    .query { rs, _ ->
                        val at = rs.getTimestamp("vernacular_lookup_at")?.toInstant()
                        val outcome = rs.getString("vernacular_lookup_outcome")
                        if (at == null || outcome == null) null else RefreshAttempt(at, RefreshOutcome.valueOf(outcome))
                    }
                    .optional()
                    .orElse(null)
            }
        }
    }

    override suspend fun record(
        taxonId: Long,
        at: Instant,
        outcome: RefreshOutcome,
    ): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                jdbcClient.sql(
                    """
                    update taxon
                       set vernacular_lookup_at = :at,
                           vernacular_lookup_outcome = :outcome
                     where id = :taxonId
                    """.trimIndent()
                )
                    .param("at", Timestamp.from(at))
                    .param("outcome", outcome.name)
                    .param("taxonId", taxonId)
                    .update()
            }
            Unit
        }
    }
}
