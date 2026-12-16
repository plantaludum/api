package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.EnrichmentStorePort
import org.plantaludum.base.observation.domain.SpeciesCoverage
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate

/**
 * Reception of a quiz. The receipt and the work it queues commit together, so a redelivered quiz is
 * acknowledged without queueing twice.
 */
internal class EnrichmentStoreAdapter(
    private val jdbc: JdbcClient,
    transactionManager: PlatformTransactionManager,
) : EnrichmentStorePort {
    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun hasReceipt(quizId: String): Either<WorkflowError, Boolean> = withContextIO {
        either {
            workflowBoundary {
                jdbc.sql("SELECT EXISTS (SELECT FROM quiz_enrichment_receipt WHERE quiz_id = :quizId)")
                    .param("quizId", quizId).query(Boolean::class.javaObjectType).single()
            }
        }
    }

    override suspend fun accept(quizId: String, speciesIds: List<String>, observationThreshold: Int): Either<WorkflowError, Unit> =
        withContextIO {
            either {
                try {
                    workflowBoundary {
                        transaction.executeWithoutResult {
                            val acquired = jdbc.sql(
                                """
                                INSERT INTO quiz_enrichment_receipt(quiz_id)
                                VALUES (:quizId) ON CONFLICT DO NOTHING RETURNING quiz_id
                                """.trimIndent(),
                            ).param("quizId", quizId).query(String::class.java).optional().isPresent
                            if (!acquired || speciesIds.isEmpty()) return@executeWithoutResult
                            val keys = speciesIds.distinct().sorted()
                            lockBatchCoordinator(jdbc)
                            lockSpecies(keys)
                            for ((speciesId, coverage) in speciesCoverage(jdbc, keys)) {
                                if (coverage.needsFastFill()) queueFast(speciesId, coverage)
                                if (coverage.isBatchCandidate(observationThreshold)) queueBatch(speciesId)
                            }
                        }
                    }
                } catch (_: TransactionException) {
                    raise(ServerError("Quiz enrichment receipt transaction failed"))
                }
            }
        }

    private fun lockSpecies(speciesIds: List<String>) {
        jdbc.sql(
            """
            INSERT INTO species_enrichment(species_id)
            SELECT s FROM unnest(CAST(:ids AS varchar[])) AS s ORDER BY s
            ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).param("ids", speciesIds.sqlArray()).update()
        jdbc.sql("SELECT species_id FROM species_enrichment WHERE species_id = ANY(:ids) ORDER BY species_id FOR UPDATE")
            .param("ids", speciesIds.sqlArray()).query(String::class.java).list()
    }

    private fun queueFast(speciesId: String, coverage: SpeciesCoverage) {
        jdbc.sql(
            """
            UPDATE species_enrichment SET fast_state = 'READY', fast_created_at = clock_timestamp(),
              fast_finished_at = NULL, fast_next_action_at = clock_timestamp(), fast_offset = 0,
              fast_initial_media = :media, fast_final_media = NULL, fast_added_media = 0
            WHERE species_id = :id AND (fast_state IS NULL OR fast_state NOT IN ('READY', 'RUNNING'))
            """.trimIndent(),
        ).param("id", speciesId).param("media", coverage.media).update()
    }

    private fun queueBatch(speciesId: String) {
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_waiting_since = clock_timestamp()
            WHERE species_id = :id AND batch_id IS NULL AND batch_waiting_since IS NULL
              AND (batch_eligible_at IS NULL OR batch_eligible_at <= clock_timestamp())
            """.trimIndent(),
        ).param("id", speciesId).update()
    }
}

internal fun lockBatchCoordinator(jdbc: JdbcClient) {
    jdbc.sql("SELECT pg_advisory_xact_lock(661000)").query { _, _ -> Unit }.single()
}

internal fun speciesCoverage(jdbc: JdbcClient, speciesIds: List<String>): Map<String, SpeciesCoverage> {
    if (speciesIds.isEmpty()) return emptyMap()
    return jdbc.sql(
        """
        WITH species(id) AS (SELECT unnest(CAST(:ids AS varchar[]))),
        matched AS (
          SELECT species.id AS species_id, o.id FROM species JOIN observation o ON o.taxon_id = species.id
          UNION
          SELECT species.id AS species_id, o.id FROM species JOIN observation o ON o.species_taxon_id = species.id
        )
        SELECT species.id, count(DISTINCT m.observation_id) AS observations,
               count(DISTINCT (m.observation_id, m.url)) FILTER (WHERE m.observation_id IS NOT NULL) AS media
        FROM species LEFT JOIN matched ON matched.species_id = species.id
        LEFT JOIN observation_media m ON m.observation_id = matched.id AND $REUSABLE_MEDIA_PREDICATE
        GROUP BY species.id ORDER BY species.id
        """.trimIndent(),
    ).param("ids", speciesIds.sqlArray()).query { row, _ ->
        row.getString("id") to SpeciesCoverage(row.getLong("observations"), row.getLong("media"))
    }.list().toMap()
}

internal fun List<String>.sqlArray() = SqlArrayValue("varchar", *toTypedArray())
