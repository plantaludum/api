package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.Timestamp
import java.time.Instant

/**
 * Upserts the per-taxon refresh state. An explicit `insert ... on conflict` is used instead of
 * `CrudRepository.save`: the id is assigned by us (a taxon id), not generated, so `save` would
 * classify the entity as existing and issue an UPDATE that silently matches no row on first write.
 */
internal class MediaRefreshStateAdapter(
    private val repository: TaxonMediaRefreshRepository,
    private val jdbcClient: JdbcClient,
) : MediaRefreshStatePort {

    override suspend fun find(taxonId: String): Either<WorkflowError, RefreshAttempt?> = withContextIO {
        either {
            workflowBoundary { repository.findById(taxonId).orElse(null) }?.toAttempt()
        }
    }

    override suspend fun findAll(taxonIds: Collection<String>): Either<WorkflowError, Map<String, RefreshAttempt>> = withContextIO {
        either {
            if (taxonIds.isEmpty()) return@either emptyMap()
            workflowBoundary { repository.findAllById(taxonIds).associate { it.taxonId to it.toAttempt() } }
        }
    }

    private fun TaxonMediaRefreshEntity.toAttempt() =
        RefreshAttempt(at = lastAttemptAt, outcome = RefreshOutcome.valueOf(lastOutcome))

    override suspend fun record(
        taxonId: String,
        at: Instant,
        outcome: RefreshOutcome,
        observationsAdded: Int,
        mediaRefreshed: Int,
    ): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                jdbcClient.sql(
                    """
                    insert into taxon_media_refresh
                        (taxon_id, last_attempt_at, last_outcome, last_observations_added, last_media_refreshed)
                    values
                        (:taxonId, :lastAttemptAt, :lastOutcome, :observationsAdded, :mediaRefreshed)
                    on conflict (taxon_id) do update set
                        last_attempt_at = excluded.last_attempt_at,
                        last_outcome = excluded.last_outcome,
                        last_observations_added = excluded.last_observations_added,
                        last_media_refreshed = excluded.last_media_refreshed
                    """.trimIndent()
                )
                    .param("taxonId", taxonId)
                    .param("lastAttemptAt", Timestamp.from(at))
                    .param("lastOutcome", outcome.name)
                    .param("observationsAdded", observationsAdded)
                    .param("mediaRefreshed", mediaRefreshed)
                    .update()
            }
            Unit
        }
    }
}
