package org.plantaludum.base.observation.adapter.out.persistence

import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.POLL_REFUSED_FINAL
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.SpeciesEstimate
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.common.ext.withContextIO
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.ResultSet
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Optional
import java.util.UUID

/**
 * Lock order, shared with the merger and the rapid lane so that no two writers can deadlock:
 * batch coordinator advisory lock, then the batch row, then species rows by id.
 *
 * A submission whose outcome is unknown is UNCERTAIN and keeps its members reserved: no expiry
 * releases them, because releasing would allow a second POST for the same request.
 */
internal class TaxonObservationsEnrichmentBatchStoreAdapter(
    private val jdbc: JdbcClient,
    transactionManager: PlatformTransactionManager,
    private val threshold: Int,
    private val target: Int,
    private val maxRecords: Long,
    private val accountSlot: String = "taxon-observations-enrichment-download",
) : TaxonObservationsEnrichmentBatchStorePort {
    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun waiting(): List<String> = withContextIO {
        if (accountUnavailable() || !windowDue()) return@withContextIO emptyList()
        jdbc.sql(
            """
            SELECT species_id FROM species_enrichment
            WHERE batch_waiting_since IS NOT NULL AND coalesce(batch_estimate_after, '-infinity') <= clock_timestamp()
            ORDER BY batch_waiting_since, species_id
            """.trimIndent(),
        ).query { row, _ -> row.getString(1) }.list()
    }

    override suspend fun freeze(estimates: Map<String, SpeciesEstimate>, fingerprint: (List<String>) -> String): BatchLease? =
        withContextIO {
            transaction.execute {
                lockBatchCoordinator(jdbc)
                if (accountUnavailable() || !windowDue()) return@execute null
                val waiting = jdbc.sql(
                    """
                    SELECT species_id FROM species_enrichment
                    WHERE batch_waiting_since IS NOT NULL AND batch_id IS NULL
                      AND (batch_eligible_at IS NULL OR batch_eligible_at <= clock_timestamp())
                      AND coalesce(batch_estimate_after, '-infinity') <= clock_timestamp()
                    ORDER BY species_id FOR UPDATE
                    """.trimIndent(),
                ).query { row, _ -> row.getString(1) }.list()
                val coverage = speciesCoverage(jdbc, waiting)
                val eligible = waiting.filter { coverage.getValue(it).isBatchCandidate(threshold) }
                for (id in waiting - eligible.toSet()) clearWaiting(id)
                // A species that arrived during the estimate joins the next batch, so arrivals cannot postpone this one.
                val candidates = eligible.filter { it in estimates }

                val priority = jdbc.sql(
                    "SELECT species_id FROM species_enrichment WHERE batch_waiting_since IS NOT NULL ORDER BY batch_waiting_since, species_id",
                ).query { row, _ -> row.getString(1) }.list().filter(candidates.toSet()::contains)
                val group = mutableListOf<String>()
                var records = 0L
                var groupFull = false
                for (species in priority) {
                    when (val estimate = estimates.getValue(species)) {
                        is SpeciesEstimate.Refused -> finishUnsubmitted(species, estimate.reason)
                        is SpeciesEstimate.Retry -> deferEstimate(species, estimate.delay)
                        SpeciesEstimate.NoLongerSpecies -> clearWaiting(species)
                        is SpeciesEstimate.Count -> when {
                            estimate.value > maxRecords -> finishUnsubmitted(species, EnrichmentReason.LIMIT)
                            groupFull -> Unit
                            group.size >= MAX_SPECIES || estimate.value > maxRecords - records -> groupFull = true
                            else -> {
                                group += species
                                records += estimate.value
                            }
                        }
                    }
                }
                if (group.isEmpty()) return@execute null
                val sorted = group.sorted()
                val id = UUID.randomUUID()
                val token = UUID.randomUUID()
                val lease = jdbc.sql(
                    """
                    INSERT INTO gbif_batch (id, species_ids, filter_sha256, observation_threshold, observation_target,
                        account_slot, state, lease_token, lease_until)
                    VALUES (:id, :keys, :fingerprint, :threshold, :target,
                        :account, 'SUBMITTING', :token, clock_timestamp() + interval '60 seconds')
                    RETURNING *
                    """.trimIndent(),
                ).params(mapOf("id" to id, "keys" to sorted.sqlArray(), "fingerprint" to fingerprint(sorted),
                    "threshold" to threshold, "target" to target, "token" to token, "account" to accountSlot))
                    .query { row, _ -> row.lease() }.single()
                jdbc.sql(
                    """
                    INSERT INTO gbif_batch_species(batch_id, species_id, initial_observations)
                    SELECT :id, species, initial_count FROM unnest(CAST(:keys AS varchar[]), CAST(:counts AS bigint[]))
                      AS members(species, initial_count)
                    """.trimIndent(),
                ).params(mapOf("id" to id, "keys" to sorted.sqlArray(), "counts" to SqlArrayValue(
                    "bigint", *sorted.map { coverage.getValue(it).observations }.toTypedArray(),
                ))).update()
                jdbc.sql("UPDATE species_enrichment SET batch_waiting_since = NULL, batch_estimate_after = NULL, batch_id = :id WHERE species_id = ANY(:keys)")
                    .param("id", id).param("keys", sorted.sqlArray()).update()
                jdbc.sql(
                    """
                    WITH linked AS (
                      UPDATE taxon_observations_enrichment_request_species SET awaiting_batch = false
                      WHERE awaiting_batch AND species_id = ANY(:keys)
                      RETURNING trigger_type, source_id, species_id
                    )
                    INSERT INTO taxon_observations_enrichment_request_batch
                      (trigger_type, source_id, species_id, batch_id)
                    SELECT trigger_type, source_id, species_id, :id FROM linked
                    """.trimIndent(),
                ).param("id", id).param("keys", sorted.sqlArray()).update()
                lease
            }
        }

    override suspend fun claimRemote(): BatchLease? = withContextIO {
        transaction.execute {
            jdbc.sql(
                """
                UPDATE gbif_batch SET state = 'UNCERTAIN', error = 'SUBMISSION_LEASE_EXPIRED',
                  lease_token = NULL, lease_until = NULL, next_action_at = clock_timestamp()
                WHERE state = 'SUBMITTING' AND lease_until <= clock_timestamp()
                """.trimIndent(),
            ).update()
            claim(
                """
                account_slot = :account AND (state IN ('UNCERTAIN','POLLING')
                  OR (state = 'SUSPENDED' AND download_key IS NOT NULL AND error IS DISTINCT FROM '$POLL_REFUSED_FINAL')
                  OR (state = 'DONE' AND doi IS NULL))
                """.trimIndent(),
                import = false,
            )
        }
    }

    override suspend fun claimImport(): BatchLease? = withContextIO {
        transaction.execute {
            lockBatchCoordinator(jdbc)
            claim(
                """
                state = 'IMPORTING' OR (state = 'READY_TO_SAVE'
                  AND NOT EXISTS (SELECT FROM gbif_batch WHERE state = 'IMPORTING'))
                """.trimIndent(),
                import = true,
            )
        }
    }

    override suspend fun claimDiagnostics(): BatchLease? = withContextIO {
        claim("state = 'DIAGNOSING'", import = false)
    }

    private fun claim(stateCondition: String, import: Boolean): BatchLease? = jdbc.sql(
        """
        WITH item AS (
          SELECT id FROM gbif_batch WHERE ($stateCondition)
            AND next_action_at <= clock_timestamp() AND (lease_until IS NULL OR lease_until <= clock_timestamp())
          ORDER BY next_action_at,id FOR UPDATE SKIP LOCKED LIMIT 1
        )
        UPDATE gbif_batch AS b
        SET lease_token = :token, lease_until = clock_timestamp() + interval '60 seconds',
            state = CASE WHEN :import AND b.state = 'READY_TO_SAVE' THEN 'IMPORTING' ELSE b.state END
        FROM item WHERE b.id = item.id
        RETURNING b.*
        """.trimIndent(),
    ).param("token", UUID.randomUUID()).param("import", import).param("account", accountSlot)
        .query { row, _ -> row.lease() }.optional().orElse(null)

    override suspend fun renew(lease: BatchLease): Boolean = withContextIO {
        jdbc.sql("$lockOwned UPDATE gbif_batch SET lease_until = clock_timestamp() + interval '60 seconds' WHERE $locked")
            .params(lease.parameters()).update() == 1
    }

    override suspend fun owned(lease: BatchLease): Boolean = withContextIO {
        jdbc.sql("SELECT EXISTS (SELECT FROM gbif_batch WHERE $owned)")
            .params(lease.parameters()).query(Boolean::class.javaObjectType).single()
    }

    override suspend fun attach(lease: BatchLease, key: String): AttachResult = withContextIO {
        transaction.execute {
            lockBatchCoordinator(jdbc)
            val acquired = jdbc.sql("$lockOwned SELECT id FROM locked WHERE lease_until > clock_timestamp()")
                .params(lease.parameters()).query(UUID::class.java).optional().isPresent
            if (!acquired) return@execute AttachResult.LEASE_LOST
            val conflict = jdbc.sql(
                """
                SELECT CASE WHEN bool_or(other.download_key = :key) THEN 'KEY_IN_USE'
                  WHEN bool_or(other.account_slot = batch.account_slot AND other.state IN ('SUBMITTING', 'POLLING', 'SUSPENDED'))
                  THEN 'ACCOUNT_BUSY' END
                FROM gbif_batch batch JOIN gbif_batch other ON other.id <> batch.id
                WHERE batch.id = :id
                """.trimIndent(),
            ).params(mapOf("id" to lease.id, "key" to key)).query { row, _ -> Optional.ofNullable(row.getString(1)) }.single()
            if (conflict.isPresent) return@execute AttachResult.valueOf(conflict.get())
            val updated = jdbc.sql(
                """
                $lockOwned
                UPDATE gbif_batch SET state = 'POLLING', download_key = :key, attempts = 0,
                  last_progress_at = clock_timestamp(), next_action_at = clock_timestamp(),
                  account_granted_until = NULL, lease_token = NULL, lease_until = NULL, error = NULL
                WHERE $locked
                """.trimIndent(),
            ).params(lease.parameters() + ("key" to key)).update()
            if (updated == 1) AttachResult.ATTACHED else AttachResult.LEASE_LOST
        }!!
    }

    override suspend fun defer(
        lease: BatchLease, state: BatchState, delay: Duration, error: String?, attempts: Int, status: GbifDownloadStatus?,
    ) {
        withContextIO {
            jdbc.sql(
                """
                $lockOwned
                UPDATE gbif_batch SET state = :state, next_action_at = clock_timestamp() + :seconds * interval '1 second',
                  error = :error, attempts = :attempts,
                  last_progress_at = CASE WHEN CAST(:status AS varchar) IS NOT NULL AND remote_status IS DISTINCT FROM :status
                    THEN clock_timestamp() ELSE last_progress_at END,
                  remote_status = coalesce(:status, remote_status), download_link = coalesce(:link, download_link),
                  total_records = coalesce(:records, total_records), size_bytes = coalesce(:size, size_bytes),
                  doi = coalesce(:doi, doi), lease_token = NULL, lease_until = NULL
                WHERE $locked
                """.trimIndent(),
            ).params(lease.parameters() + mapOf(
                "state" to state.name, "seconds" to (delay.seconds + if (delay.nano == 0) 0 else 1), "error" to error, "attempts" to attempts,
                "status" to status?.status?.take(128), "link" to status?.downloadLink, "records" to status?.totalRecords,
                "size" to status?.sizeBytes, "doi" to status?.doi,
                )).update()
        }
    }

    override suspend fun grantAccountSlot(lease: BatchLease, delay: Duration) {
        withContextIO {
            jdbc.sql(
                "$lockOwned UPDATE gbif_batch SET account_granted_until = clock_timestamp() + :seconds * interval '1 second' WHERE $locked",
            ).params(lease.parameters() + ("seconds" to delay.toSeconds())).update()
        }
    }

    override suspend fun quota(lease: BatchLease, delay: Duration) = finish(lease) {
        jdbc.sql(
            """
            UPDATE gbif_batch SET state = 'QUOTA', error = 'QUOTA',
              next_action_at = clock_timestamp() + :seconds * interval '1 second', lease_token = NULL, lease_until = NULL
            WHERE $owned
            """.trimIndent(),
        ).params(lease.parameters() + ("seconds" to delay.toSeconds())).update().also(::requireOne)
        jdbc.sql(
            """
            UPDATE taxon_observations_enrichment_request_species r SET awaiting_batch = true
            FROM taxon_observations_enrichment_request_batch b
            WHERE b.batch_id = :id AND (r.trigger_type, r.source_id, r.species_id) = (b.trigger_type, b.source_id, b.species_id)
            """.trimIndent(),
        ).param("id", lease.id).update()
        jdbc.sql("DELETE FROM gbif_batch_species WHERE batch_id = :id").param("id", lease.id).update()
        jdbc.sql("UPDATE species_enrichment SET batch_waiting_since = :frozen, batch_id = NULL WHERE batch_id = :id")
            .param("frozen", OffsetDateTime.ofInstant(lease.frozenAt, java.time.ZoneOffset.UTC)).param("id", lease.id).update()
        Unit
    }

    override suspend fun fail(
        lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome, status: GbifDownloadStatus?,
    ) = finish(lease) {
        jdbc.sql(
            """
            UPDATE gbif_batch_species b SET outcome = :outcome, reason = :reason, finished_at = clock_timestamp()
            WHERE b.batch_id = :id AND b.finished_at IS NULL
            """.trimIndent(),
        ).param("id", lease.id).param("outcome", outcome.name).param("reason", reason.name).update()
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_id = NULL, batch_outcome = :outcome, batch_reason = :reason,
              batch_finished_at = clock_timestamp(), batch_eligible_at = clock_timestamp() + interval '1 hour' WHERE batch_id = :id
            """.trimIndent(),
        ).param("id", lease.id).param("outcome", outcome.name).param("reason", reason.name).update()
        jdbc.sql(
            """
            UPDATE gbif_batch SET state = 'FAILED', error = :reason, lease_token = NULL, lease_until = NULL,
              finished_at = clock_timestamp(),
              remote_status = coalesce(:status, remote_status), total_records = coalesce(:records, total_records),
              size_bytes = coalesce(:size, size_bytes), doi = coalesce(:doi, doi)
            WHERE $owned
            """.trimIndent(),
        ).params(lease.parameters() + mapOf(
            "reason" to reason.name, "status" to status?.status?.take(128), "records" to status?.totalRecords,
            "size" to status?.sizeBytes, "doi" to status?.doi,
        )).update().also(::requireOne)
        Unit
    }

    override suspend fun registerArchive(lease: BatchLease, sha256: String): Boolean = withContextIO {
        jdbc.sql(
            "$lockOwned UPDATE gbif_batch SET zip_sha256 = :sha256 WHERE $locked AND (zip_sha256 IS NULL OR zip_sha256 = :sha256)",
        ).params(lease.parameters() + ("sha256" to sha256)).update() == 1
    }

    override suspend fun holdArchive(
        lease: BatchLease, reason: EnrichmentReason, outcome: EnrichmentOutcome, status: GbifDownloadStatus?,
    ) = finish(lease) {
        val params = lease.parameters() + mapOf(
            "reason" to reason.name, "outcome" to outcome.name, "status" to status?.status?.take(128),
            "records" to status?.totalRecords, "size" to status?.sizeBytes, "doi" to status?.doi,
        )
        jdbc.sql(
            """
            UPDATE gbif_batch_species SET reason = :reason WHERE batch_id = :id AND finished_at IS NULL
            """.trimIndent(),
        ).params(params).update()
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_outcome = :outcome, batch_reason = :reason
            WHERE batch_id = :id
            """.trimIndent(),
        ).params(params).update()
        jdbc.sql(
            """
            UPDATE gbif_batch SET state = 'ARCHIVE_HELD', finished_at = clock_timestamp(), error = :reason,
              remote_status = coalesce(:status, remote_status), total_records = coalesce(:records, total_records),
              size_bytes = coalesce(:size, size_bytes), doi = coalesce(:doi, doi), lease_token = NULL, lease_until = NULL
            WHERE $owned
            """.trimIndent(),
        ).params(params).update().also(::requireOne)
        Unit
    }

    override suspend fun importCompleted(id: UUID): Boolean = withContextIO {
        jdbc.sql("SELECT EXISTS (SELECT FROM gbif_batch WHERE id = :id AND state = 'DONE')")
            .param("id", id).query(Boolean::class.javaObjectType).single()
    }

    override suspend fun mayPurgeArchive(id: UUID, olderThanDay: Boolean): Boolean = withContextIO {
        jdbc.sql(
            """
            SELECT CASE WHEN lease_until > clock_timestamp() THEN false
              WHEN state = 'DONE' THEN true
              WHEN state IN ('FAILED','ARCHIVE_HELD') THEN coalesce(finished_at <= clock_timestamp() - interval '7 days', false)
              ELSE false END
            FROM gbif_batch WHERE id = :id
            """.trimIndent(),
        ).param("id", id).query(Boolean::class.javaObjectType).optional().orElse(olderThanDay)
    }

    override suspend fun pendingDiagnostics(lease: BatchLease): List<String> = withContextIO {
        jdbc.sql(
            """
            SELECT s.species_id FROM gbif_batch_species s
            WHERE s.batch_id = :id AND s.finished_at IS NULL AND s.reason = 'TAXON_UNVERIFIED'
              AND s.import_next_attempt_at <= clock_timestamp()
              AND EXISTS(SELECT FROM gbif_batch WHERE $owned)
            ORDER BY s.species_id
            """.trimIndent(),
        ).params(lease.parameters()).query { row, _ -> row.getString(1) }.list()
    }

    override suspend fun postponeDiagnostic(lease: BatchLease, species: String, delay: Duration) =
        finish(lease, species) {
            jdbc.sql(
                """
                UPDATE gbif_batch_species SET import_next_attempt_at = clock_timestamp() + :seconds * interval '1 second'
                WHERE batch_id = :id AND species_id = :species AND reason = 'TAXON_UNVERIFIED'
                  AND finished_at IS NULL AND EXISTS (SELECT FROM gbif_batch WHERE $owned)
                """.trimIndent(),
            ).params(lease.parameters() + mapOf("species" to species, "seconds" to delay.toSeconds())).update()
            Unit
        }

    override suspend fun finishDiagnostic(lease: BatchLease, species: String, taxonExists: Boolean) =
        finish(lease, species) {
            val coverage = speciesCoverage(jdbc, listOf(species)).getValue(species)
            val expiry = if (taxonExists) 30 * 24 else 1
            val outcome = if (taxonExists) EnrichmentOutcome.EMPTY else EnrichmentOutcome.FAILED
            val reason = if (taxonExists) EnrichmentReason.NO_SOURCE else EnrichmentReason.TAXON_NOT_FOUND
            val params = lease.parameters() + mapOf(
                "species" to species, "outcome" to outcome.name, "reason" to reason.name, "hours" to expiry,
                "count" to coverage.observations, "deficit" to coverage.deficit(lease.target),
            )
            jdbc.sql(
                """
                UPDATE gbif_batch_species SET outcome = :outcome, reason = :reason, finished_at = clock_timestamp(),
                  final_observations = :count, deficit = :deficit
                WHERE batch_id = :id AND species_id = :species AND finished_at IS NULL AND reason = 'TAXON_UNVERIFIED'
                """.trimIndent(),
            ).params(params).update().also(::requireOne)
            jdbc.sql(
                """
                UPDATE species_enrichment SET batch_id = NULL, batch_outcome = :outcome, batch_reason = :reason,
                  batch_finished_at = clock_timestamp(), batch_eligible_at = clock_timestamp() + :hours * interval '1 hour'
                WHERE species_id = :species AND batch_id = :id AND EXISTS (SELECT FROM gbif_batch WHERE $owned)
                """.trimIndent(),
            ).params(params).update().also(::requireOne)
            Unit
        }

    override suspend fun finishOrAwaitDiagnostics(lease: BatchLease): Boolean = withContextIO {
        jdbc.sql(
            """
            $lockOwned,
            diagnostics AS (
              SELECT count(*) FILTER (WHERE reason = 'TAXON_UNVERIFIED') AS waiting,
                     count(*) FILTER (WHERE reason IS DISTINCT FROM 'TAXON_UNVERIFIED') AS regular,
                     min(import_next_attempt_at) AS resume
              FROM gbif_batch_species WHERE batch_id = :id AND finished_at IS NULL
            )
            UPDATE gbif_batch SET state = CASE WHEN diagnostics.waiting > 0 THEN 'DIAGNOSING'
                WHEN EXISTS (SELECT FROM species_enrichment WHERE batch_id = :id AND batch_outcome = 'FAILED') THEN 'ARCHIVE_HELD'
                ELSE 'DONE' END,
              finished_at = CASE WHEN diagnostics.waiting = 0 THEN clock_timestamp() END,
              next_action_at = coalesce(diagnostics.resume, clock_timestamp()), lease_token = NULL, lease_until = NULL
            FROM diagnostics WHERE $locked AND diagnostics.regular = 0
            """.trimIndent(),
        ).params(lease.parameters()).update() == 1
    }

    private suspend fun finish(lease: BatchLease, species: String? = null, apply: () -> Unit) = withContextIO {
        transaction.executeWithoutResult {
            lockBatchCoordinator(jdbc)
            val acquired = jdbc.sql("$lockOwned SELECT id FROM locked WHERE lease_until > clock_timestamp()")
                .params(lease.parameters()).query(UUID::class.java).optional().isPresent
            if (!acquired) return@executeWithoutResult
            jdbc.sql(
                """
                SELECT species_id FROM species_enrichment
                WHERE batch_id = :id AND (CAST(:species AS varchar) IS NULL OR species_id = :species)
                ORDER BY species_id FOR UPDATE
                """.trimIndent(),
            ).param("id", lease.id).param("species", species).query(String::class.java).list()
            val stillOwned = jdbc.sql("SELECT EXISTS (SELECT FROM gbif_batch WHERE $owned)")
                .params(lease.parameters()).query(Boolean::class.javaObjectType).single()
            if (!stillOwned) return@executeWithoutResult
            apply()
        }
    }

    private fun accountUnavailable(): Boolean = jdbc.sql(
        """
        SELECT EXISTS (
          SELECT FROM gbif_batch WHERE account_slot = :account
            AND (state IN ('SUBMITTING','POLLING','SUSPENDED')
              OR state = 'QUOTA' AND next_action_at > clock_timestamp()
              OR state = 'UNCERTAIN' AND (account_granted_until IS NULL OR account_granted_until <= clock_timestamp()))
        )
        """.trimIndent(),
    ).param("account", accountSlot).query(Boolean::class.javaObjectType).single()

    private fun windowDue(): Boolean = jdbc.sql(
        """
        SELECT EXISTS (SELECT FROM species_enrichment WHERE batch_waiting_since <= clock_timestamp() - interval '60 seconds'
          AND coalesce(batch_estimate_after, '-infinity') <= clock_timestamp())
        """.trimIndent(),
    ).query(Boolean::class.javaObjectType).single()

    private fun clearWaiting(species: String) {
        jdbc.sql("UPDATE species_enrichment SET batch_waiting_since = NULL, batch_estimate_after = NULL WHERE species_id = :species")
            .param("species", species).update()
    }

    private fun deferEstimate(species: String, delay: Duration) {
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_estimate_after = clock_timestamp() + :seconds * interval '1 second',
              batch_reason = 'TAXON_UNVERIFIED' WHERE species_id = :species
            """.trimIndent(),
        ).param("species", species).param("seconds", delay.toSeconds()).update()
    }

    private fun finishUnsubmitted(species: String, reason: EnrichmentReason) {
        val outcome = if (reason == EnrichmentReason.LIMIT) EnrichmentOutcome.OVERSIZE else EnrichmentOutcome.FAILED
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_waiting_since = NULL, batch_estimate_after = NULL, batch_finished_at = clock_timestamp(),
              batch_outcome = :outcome, batch_reason = :reason, batch_eligible_at = clock_timestamp() + interval '1 hour'
            WHERE species_id = :species
            """.trimIndent(),
        ).params(mapOf("species" to species, "outcome" to outcome.name, "reason" to reason.name)).update()
    }

    private fun ResultSet.lease(): BatchLease {
        val ids = getArray("species_ids")
        val species = try {
            (ids.array as Array<*>).map { it as String }
        } finally {
            ids.free()
        }
        return BatchLease(
            getObject("id", UUID::class.java), getObject("lease_token", UUID::class.java), BatchState.valueOf(getString("state")),
            species, getObject("frozen_at", OffsetDateTime::class.java).toInstant(),
            getObject("last_progress_at", OffsetDateTime::class.java).toInstant(), getString("filter_sha256"),
            getInt("observation_target"), getString("download_key"), getString("remote_status"), getInt("attempts"),
            getString("doi"), getString("download_link"), getObject("size_bytes", Long::class.javaObjectType),
            getString("zip_sha256"), getString("error"),
        )
    }

    private fun BatchLease.parameters() = mapOf("id" to id, "token" to token)
    private fun requireOne(count: Int) = check(count == 1) { "A GBIF batch lease expired before commit" }

    private companion object {
        const val owned = "id = :id AND lease_token = :token AND lease_until > clock_timestamp()"
        const val lockOwned = """
          WITH locked AS MATERIALIZED (
            SELECT id, lease_until FROM gbif_batch WHERE id = :id AND lease_token = :token FOR UPDATE
          )
        """
        const val locked = "id IN (SELECT id FROM locked WHERE lease_until > clock_timestamp())"
        const val MAX_SPECIES = 99_990
    }
}
