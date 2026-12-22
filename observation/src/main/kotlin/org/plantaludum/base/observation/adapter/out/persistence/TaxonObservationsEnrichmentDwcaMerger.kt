package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.base.observation.domain.ImportOutcome
import org.plantaludum.base.observation.domain.SpeciesCoverage
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import java.security.MessageDigest
import java.sql.Connection
import java.util.HexFormat
import java.util.UUID

/**
 * Merges a staged enrichment archive on the connection that holds the staging tables, one species after
 * the other in blocks of occurrences. A block and the cursor that records it commit together, so a
 * resumed import neither repeats nor skips rows. Locks are taken in the order batch, species,
 * occurrence id groups, rows, which the other writers of observations also follow.
 *
 * The fingerprint of a species' rows is kept from the first attempt: the cursor only means
 * something for the same content, so a different one fails the species instead of resuming.
 */
internal class TaxonObservationsEnrichmentDwcaMerger(private val connection: Connection) {
    private val jdbc = JdbcClient.create(SingleConnectionDataSource(connection, true))
    private val log = structuredLogger(TaxonObservationsEnrichmentDwcaMerger::class)

    fun merge(
        lease: BatchLease,
        dataset: String?,
        licenses: Set<String>,
        malformedRows: Long,
        malformedMedia: Long,
    ): Either<WorkflowError, Unit> {
        buildProjection(lease, dataset, licenses)
        recordProhibitions(lease)
        val unattributed = jdbc.sql(
            "SELECT count(DISTINCT gbif_id) FROM dwca_enrichment_rows r WHERE NOT EXISTS " +
                "(SELECT FROM dwca_enrichment_rows own WHERE own.gbif_id = r.gbif_id AND own.member IS NOT NULL)",
        ).query(Long::class.javaObjectType).single() + malformedRows
        val attributable = jdbc.sql("SELECT EXISTS (SELECT FROM dwca_enrichment_rows WHERE member IS NOT NULL)")
            .query(Boolean::class.javaObjectType).single()
        val hasRecords = jdbc.sql("SELECT EXISTS (SELECT FROM dwca_enrichment_rows)").query(Boolean::class.javaObjectType).single()
        if ((hasRecords && !attributable) || (!hasRecords && malformedRows > 0)) {
            return Either.Left(ServerError(ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH))
        }

        if (malformedRows + malformedMedia > 0) {
            log.atWarn {
                message = "GBIF enrichment batch rejected malformed lines"
                fields(
                    LogFields.BATCH_ID to lease.id,
                    "rejected.occurrences" to malformedRows,
                    "rejected.media" to malformedMedia,
                )
            }
        }
        assertLease(lease)
        jdbc.sql("UPDATE gbif_batch SET unattributed_count = :count WHERE $OWNED")
            .params(lease.params() + ("count" to unattributed + malformedMedia)).update().also(::requireLease)
        connection.commit()

        val due = jdbc.sql(
            """
            SELECT species_id FROM gbif_batch_species
            WHERE batch_id = :batch AND finished_at IS NULL
              AND reason IS DISTINCT FROM 'TAXON_UNVERIFIED'
              AND (import_next_attempt_at IS NULL OR import_next_attempt_at <= clock_timestamp())
            ORDER BY species_id
            """.trimIndent(),
        ).param("batch", lease.id).query { row, _ -> row.getString(1) }.list()
        connection.commit()
        for (species in due) {
            try {
                mergeSpecies(lease, species)
            } catch (failure: DataAccessException) {
                connection.rollback()
                recordFailure(lease, species)
                log.atWarn {
                    message = "GBIF enrichment batch import interrupted for a species"
                    fields(
                        LogFields.BATCH_ID to lease.id,
                        LogFields.SPECIES to species,
                        LogFields.ERROR_TYPE to failure.javaClass.simpleName,
                    )
                }
            }
        }
        assertLease(lease)
        val open = jdbc.sql("SELECT EXISTS (SELECT FROM gbif_batch_species WHERE batch_id = :batch AND finished_at IS NULL)")
            .param("batch", lease.id).query(Boolean::class.javaObjectType).single()
        val pendingImport = jdbc.sql(
            "SELECT EXISTS (SELECT FROM gbif_batch_species WHERE batch_id = :batch AND finished_at IS NULL AND reason IS DISTINCT FROM 'TAXON_UNVERIFIED')",
        ).param("batch", lease.id).query(Boolean::class.javaObjectType).single()
        val held = jdbc.sql("SELECT EXISTS (SELECT FROM species_enrichment WHERE batch_id = :batch AND batch_outcome = 'FAILED')")
            .param("batch", lease.id).query(Boolean::class.javaObjectType).single()
        val state = when {
            pendingImport -> "IMPORTING"
            open -> "DIAGNOSING"
            held -> "ARCHIVE_HELD"
            else -> "DONE"
        }
        jdbc.sql(
            """
            UPDATE gbif_batch SET state = :state, lease_token = NULL, lease_until = NULL,
              finished_at = CASE WHEN CAST(:state AS varchar) IN ('DONE','ARCHIVE_HELD') THEN clock_timestamp() END,
              next_action_at = coalesce(
                (SELECT min(import_next_attempt_at) FROM gbif_batch_species WHERE batch_id = :batch AND finished_at IS NULL
                  AND (CAST(:state AS varchar) <> 'IMPORTING' OR reason IS DISTINCT FROM 'TAXON_UNVERIFIED')),
                clock_timestamp()
              )
            WHERE $OWNED
            """.trimIndent(),
        ).params(lease.params() + ("state" to state)).update().also(::requireLease)
        connection.commit()
        return Either.Right(Unit)
    }

    /**
     * The blocks only see projected occurrences, but a prohibition also stands for an occurrence the
     * import leaves out. All of them are recorded first, even when the archive is then refused.
     */
    private fun recordProhibitions(lease: BatchLease) {
        // A media without its own licence is under the licence of its occurrence, as in ./ingest.
        val forbidden = """
            FROM dwca_media m WHERE m.license_type = 'ALL_RIGHTS_RESERVED' OR (m.license_type IS NULL AND EXISTS (
              SELECT FROM dwca_occurrence o WHERE o.gbif_id = m.gbif_id AND o.license_type = 'ALL_RIGHTS_RESERVED'
            ))
        """.trimIndent()
        val ids = jdbc.sql("SELECT m.gbif_id $forbidden UNION SELECT gbif_id FROM dwca_enrichment_nd").query { row, _ -> row.getLong(1) }.list()
        if (ids.isNotEmpty()) {
            assertLease(lease)
            lockOccurrenceIds(jdbc, ids)
            jdbc.sql("INSERT INTO observation_media_permanent_denial(gbif_id,url) SELECT m.gbif_id, m.url $forbidden ON CONFLICT DO NOTHING").update()
            jdbc.sql(
                """
                UPDATE observation_media stored SET license_type = 'NO_DERIVATIVES'
                FROM observation o
                WHERE stored.observation_id = o.id AND stored.license_type NOT IN ('NO_DERIVATIVES', 'ALL_RIGHTS_RESERVED')
                  AND (o.gbif_id, stored.url) IN (SELECT gbif_id,url FROM dwca_enrichment_nd)
                """.trimIndent(),
            ).update()
            insertNdMarkers("observation")
            jdbc.sql(
                """
                DELETE FROM observation_media m USING observation o, observation_media_permanent_denial denied
                WHERE o.id = m.observation_id AND denied.gbif_id = o.gbif_id AND denied.url = m.url
                  AND o.gbif_id IN (SELECT m.gbif_id $forbidden)
                """.trimIndent(),
            ).update()
            checkLease(lease)
        }
        connection.commit()
    }

    private fun insertNdMarkers(parents: String) {
        jdbc.sql(
            """
            INSERT INTO observation_media(observation_id, type, url, license_type)
            SELECT o.id, 'STILL_IMAGE', nd.url, 'NO_DERIVATIVES'
            FROM $parents o JOIN dwca_enrichment_nd nd USING(gbif_id)
            WHERE NOT EXISTS (SELECT FROM observation_media m WHERE m.observation_id = o.id AND m.url = nd.url)
              AND NOT EXISTS (SELECT FROM observation_media_permanent_denial d WHERE d.gbif_id = nd.gbif_id AND d.url = nd.url)
            """.trimIndent(),
        ).update()
    }

    private fun buildProjection(lease: BatchLease, dataset: String?, licenses: Set<String>) {
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_nd AS
            SELECT DISTINCT m.gbif_id, m.url FROM dwca_media m
            WHERE m.license_type = 'NO_DERIVATIVES' OR (m.license_type IS NULL AND EXISTS (
              SELECT FROM dwca_occurrence o WHERE o.gbif_id = m.gbif_id AND o.license_type = 'NO_DERIVATIVES'
            ))
            """.trimIndent(),
        ).update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_nd(gbif_id,url)").update()
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_rows AS
            SELECT o.*, coalesce(a.species_key, b.species_key) AS resolved_species,
              coalesce(CASE WHEN a.species_key IS NOT NULL THEN a.taxon_key END, b.taxon_key) AS exact,
              member.species_id AS member, hinted.species_id AS hinted_member,
              (a.species_key IS NOT NULL AND b.species_key IS NOT NULL AND a.species_key <> b.species_key)
                OR (hinted.species_id IS NOT NULL AND coalesce(a.species_key,b.species_key) IS NOT NULL
                    AND coalesce(a.species_key,b.species_key) <> hinted.species_id) AS conflicting_taxa
            FROM dwca_occurrence o
            LEFT JOIN dwca_taxon a ON a.taxon_key = o.taxon_key
            LEFT JOIN dwca_taxon b ON b.taxon_key = o.accepted_taxon_key
            LEFT JOIN gbif_batch_species member ON member.batch_id = :batch
              AND member.species_id = coalesce(a.species_key,b.species_key)
            LEFT JOIN gbif_batch_species hinted ON hinted.batch_id = :batch AND hinted.species_id = o.species_hint
            """.trimIndent(),
        ).param("batch", lease.id).update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_rows(gbif_id)").update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_rows(member, gbif_id)").update()
        jdbc.sql("ANALYZE dwca_enrichment_rows").update()
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_occurrence AS
            WITH coherent AS (
              SELECT gbif_id FROM dwca_enrichment_rows GROUP BY gbif_id
              HAVING count(DISTINCT (dataset_key, resolved_species)) = 1 AND NOT bool_or(conflicting_taxa)
                AND count(DISTINCT coalesce(license_type, '')) = 1
            )
            SELECT DISTINCT ON (r.gbif_id) r.*
            FROM dwca_enrichment_rows r JOIN coherent USING(gbif_id)
            WHERE r.member IS NOT NULL AND r.dataset_key ~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$'
              AND CASE WHEN CAST(:dataset AS text) IS NULL THEN r.basis_of_record = 'HUMAN_OBSERVATION' ELSE r.dataset_key = :dataset END
              AND upper(r.occurrence_status) IN ('PRESENT', 'DETECTED')
              AND r.event_date IS NOT NULL AND r.license_type IN (:licenses)
            ORDER BY r.gbif_id, r.line DESC
            """.trimIndent(),
        ).param("dataset", dataset, java.sql.Types.VARCHAR).param("licenses", licenses).update()
        jdbc.sql("CREATE UNIQUE INDEX ON dwca_enrichment_occurrence(gbif_id)").update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_occurrence(member,gbif_id)").update()
        jdbc.sql("ANALYZE dwca_enrichment_occurrence").update()
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_media AS
            SELECT m.gbif_id, m.url, min(m.line) AS line, min(coalesce(m.license_type,o.license_type)) AS license_type,
              min(m.rights_holder) AS rights_holder, min(m.created_date) AS created_date,
              bool_or(m.license_type IS NOT NULL) AS declared_license
            FROM dwca_media m JOIN dwca_enrichment_occurrence o USING(gbif_id)
            WHERE NOT EXISTS (
              SELECT FROM dwca_rejected_media r WHERE r.gbif_id = m.gbif_id AND (r.url IS NULL OR r.url = m.url)
            )
            GROUP BY m.gbif_id, m.url
            HAVING count(DISTINCT (coalesce(m.license_type,o.license_type),m.rights_holder)) = 1
              AND bool_and(coalesce(m.license_type,o.license_type) IN (:licenses))
              AND (bool_or(m.license_type IS NOT NULL) OR bool_or(m.rights_holder IS NOT NULL))
            """.trimIndent(),
        ).param("licenses", licenses).update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_media(gbif_id)").update()
        // A missing credit on a damaged line is not evidence that two publishers disagree.
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_denied AS
            SELECT m.gbif_id, m.url FROM dwca_media m JOIN dwca_enrichment_occurrence o USING(gbif_id)
            GROUP BY m.gbif_id, m.url
            HAVING bool_or(m.license_type = 'ALL_RIGHTS_RESERVED')
              OR count(DISTINCT (coalesce(m.license_type,o.license_type),m.rights_holder))
                FILTER (WHERE NOT m.recovered) > 1
            """.trimIndent(),
        ).update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_denied(gbif_id)").update()
        buildDiagnostics(dataset, licenses)
        jdbc.sql(
            """
            DELETE FROM dwca_enrichment_occurrence o WHERE NOT EXISTS (SELECT FROM dwca_enrichment_media m WHERE m.gbif_id = o.gbif_id)
              AND NOT EXISTS (SELECT FROM dwca_enrichment_denied m WHERE m.gbif_id = o.gbif_id)
            """.trimIndent(),
        ).update()
        // Known credits are read back within the block that replaces the media, and must not outlive its commit.
        jdbc.sql(
            "CREATE TEMP TABLE dwca_enrichment_credit (observation_id bigint, url text, rights_holder text) ON COMMIT DELETE ROWS",
        ).update()
        jdbc.sql(
            """
            INSERT INTO gbif_observation_dataset(dataset_key)
            SELECT DISTINCT o.dataset_key FROM dwca_enrichment_occurrence o
            WHERE NOT EXISTS (SELECT FROM gbif_observation_dataset d WHERE d.dataset_key = o.dataset_key)
            ORDER BY o.dataset_key ON CONFLICT (dataset_key) DO NOTHING
            """.trimIndent(),
        ).update()
        connection.commit()
    }

    private fun buildDiagnostics(dataset: String?, licenses: Set<String>) {
        jdbc.sql(
            """
            CREATE TEMP TABLE dwca_enrichment_diagnostic AS
            SELECT DISTINCT ON (r.gbif_id) coalesce(r.hinted_member,r.member) AS species,
              coalesce(r.occurrence_status,'<missing>') AS status,
              CASE
                WHEN r.conflicting_taxa THEN 'TAXON_CONFLICT'
                WHEN r.member IS NULL THEN 'TAXON_NOT_CONFIRMED'
                WHEN upper(coalesce(r.occurrence_status,'')) NOT IN ('PRESENT','DETECTED') THEN 'OCCURRENCE_STATUS'
                WHEN r.dataset_key IS NULL OR r.dataset_key !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$'
                  OR (CAST(:dataset AS text) IS NOT NULL AND r.dataset_key <> :dataset) THEN 'DATASET'
                WHEN CAST(:dataset AS text) IS NULL AND r.basis_of_record IS DISTINCT FROM 'HUMAN_OBSERVATION' THEN 'BASIS_OF_RECORD'
                WHEN r.event_date IS NULL THEN 'EVENT_DATE'
                WHEN r.license_type IS NULL OR r.license_type NOT IN (:licenses) THEN 'OCCURRENCE_LICENSE'
                WHEN q.gbif_id IS NULL THEN 'CONFLICTING_OCCURRENCE'
                WHEN NOT EXISTS (SELECT FROM dwca_enrichment_media m WHERE m.gbif_id = r.gbif_id) THEN 'NO_REUSABLE_MEDIA'
              END AS reason
            FROM dwca_enrichment_rows r LEFT JOIN dwca_enrichment_occurrence q USING (gbif_id)
            WHERE coalesce(r.hinted_member,r.member) IS NOT NULL
            ORDER BY r.gbif_id, r.line DESC
            """.trimIndent(),
        ).param("dataset", dataset, java.sql.Types.VARCHAR).param("licenses", licenses).update()
        jdbc.sql("CREATE INDEX ON dwca_enrichment_diagnostic(species)").update()
    }

    private fun mergeSpecies(lease: BatchLease, species: String) {
        val params = lease.params() + ("species" to species)
        val fingerprint = fingerprint(species)
        val source = jdbc.sql("SELECT count(DISTINCT gbif_id) FROM dwca_enrichment_rows WHERE member = :species")
            .param("species", species).query(Long::class.javaObjectType).single()
        lockSpecies(lease, species)
        val assignment = jdbc.sql(
            """
            UPDATE gbif_batch_species SET source_count = :source, projection_sha256 = :sha,
              raw_status_counts = coalesce((SELECT jsonb_object_agg(status, n) FROM (
                SELECT status, count(*) n FROM dwca_enrichment_diagnostic WHERE species = :species GROUP BY status
              ) s), '{}'),
              rejection_counts = coalesce((SELECT jsonb_object_agg(reason, n) FROM (
                SELECT reason, count(*) n FROM dwca_enrichment_diagnostic
                WHERE species = :species AND reason IS NOT NULL GROUP BY reason
              ) s), '{}')
            WHERE batch_id = :batch AND species_id = :species AND finished_at IS NULL
              AND (projection_sha256 IS NULL OR projection_sha256 = :sha)
            """.trimIndent(),
        ).params(params + mapOf("source" to source, "sha" to fingerprint)).update()
        if (assignment != 1) {
            finishSpecies(lease, species, ImportOutcome(EnrichmentOutcome.FAILED, EnrichmentReason.ARCHIVE_MISMATCH, deficit(lease, species)))
            return
        }
        checkLease(lease)
        connection.commit()

        while (true) {
            lockSpecies(lease, species)
            val last = jdbc.sql(
                "SELECT coalesce(last_gbif_id, 0) FROM gbif_batch_species WHERE batch_id = :batch AND species_id = :species",
            ).params(params).query(Long::class.javaObjectType).single()
            val through = jdbc.sql(
                """
                SELECT coalesce(max(gbif_id), 0) FROM (
                  SELECT gbif_id FROM dwca_enrichment_occurrence
                  WHERE member = :species AND gbif_id > :last ORDER BY gbif_id LIMIT 500
                ) AS block
                """.trimIndent(),
            ).params(params + ("last" to last)).query(Long::class.javaObjectType).single()
            if (through == 0L) {
                if (source == 0L) {
                    jdbc.sql(
                        """
                        UPDATE gbif_batch_species SET reason = 'TAXON_UNVERIFIED', import_next_attempt_at = clock_timestamp()
                        WHERE batch_id = :batch AND species_id = :species
                        """.trimIndent(),
                    ).params(params).update().also(::requireLease)
                    checkLease(lease)
                    connection.commit()
                    return
                }
                val added = jdbc.sql("SELECT added_count FROM gbif_batch_species WHERE batch_id = :batch AND species_id = :species")
                    .params(params).query(Long::class.javaObjectType).single()
                val importable = jdbc.sql("SELECT importable_count FROM gbif_batch_species WHERE batch_id = :batch AND species_id = :species")
                    .params(params).query(Long::class.javaObjectType).single()
                val coverage = speciesCoverage(jdbc, listOf(species)).getValue(species)
                finishSpecies(lease, species, ImportOutcome.completed(source, importable, added, coverage, lease.target), coverage)
                return
            }
            mergeBlock(lease, species, last, through)
            connection.commit()
        }
    }

    private fun mergeBlock(lease: BatchLease, species: String, last: Long, through: Long) {
        val block = mapOf("species" to species, "last" to last, "through" to through)
        lockOccurrenceIds(jdbc, jdbc.sql(
            "SELECT gbif_id FROM dwca_enrichment_occurrence WHERE member = :species AND gbif_id > :last AND gbif_id <= :through",
        ).params(block).query { row, _ -> row.getLong(1) }.list())
        jdbc.sql(
            """
            SELECT o.id FROM dwca_enrichment_occurrence q JOIN observation o USING(gbif_id)
            JOIN gbif_observation_dataset d ON d.id = o.dataset_id AND d.dataset_key = q.dataset_key
            WHERE q.member = :species AND coalesce(o.species_taxon_id,o.taxon_id) = :species
              AND q.gbif_id > :last AND q.gbif_id <= :through
            ORDER BY o.gbif_id FOR UPDATE OF o
            """.trimIndent(),
        ).params(block).query(Long::class.javaObjectType).list()
        jdbc.sql(
            """
            INSERT INTO observation_media_permanent_denial(gbif_id,url)
            SELECT q.gbif_id, denied.url FROM dwca_enrichment_occurrence q JOIN dwca_enrichment_denied denied USING(gbif_id)
            WHERE q.member = :species AND q.gbif_id > :last AND q.gbif_id <= :through
            UNION
            SELECT q.gbif_id, m.url FROM dwca_enrichment_occurrence q JOIN observation o USING(gbif_id)
            JOIN gbif_observation_dataset d ON d.id = o.dataset_id AND d.dataset_key = q.dataset_key
            JOIN observation_media m ON m.observation_id = o.id AND m.license_type = 'ALL_RIGHTS_RESERVED'
            WHERE q.member = :species AND coalesce(o.species_taxon_id,o.taxon_id) = :species
              AND q.gbif_id > :last AND q.gbif_id <= :through
            ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).params(block).update()
        jdbc.sql(
            """
            DELETE FROM observation_media m USING observation o, observation_media_permanent_denial denied
            WHERE o.id = m.observation_id AND denied.gbif_id = o.gbif_id AND denied.url = m.url
              AND o.gbif_id IN (
                SELECT q.gbif_id FROM dwca_enrichment_occurrence q
                WHERE q.member = :species AND q.gbif_id > :last AND q.gbif_id <= :through
              )
            """.trimIndent(),
        ).params(block).update()
        jdbc.sql("TRUNCATE dwca_written").update()
        jdbc.sql(
            """
            WITH upserted AS (
              INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, dataset_id, event_date, event_time, recorded_by,
                                       decimal_latitude, decimal_longitude, country_code, locality, institution_code, source_url)
              SELECT q.exact, q.member, q.gbif_id, d.id, q.event_date, q.event_time, q.recorded_by, q.decimal_latitude,
                     q.decimal_longitude, q.country_code, q.locality, q.institution_code, q.source_url
              FROM dwca_enrichment_occurrence q JOIN gbif_observation_dataset d ON d.dataset_key = q.dataset_key
              WHERE q.member = :species AND q.gbif_id > :last AND q.gbif_id <= :through
                AND EXISTS (
                  SELECT FROM dwca_enrichment_media m WHERE m.gbif_id = q.gbif_id AND NOT EXISTS (
                    SELECT FROM observation_media_permanent_denial denied WHERE denied.gbif_id = q.gbif_id AND denied.url = m.url
                  )
                  AND (m.declared_license OR NOT EXISTS (
                    SELECT FROM observation cached JOIN observation_media nd ON nd.observation_id = cached.id
                    WHERE cached.gbif_id = q.gbif_id AND nd.url = m.url AND nd.license_type = 'NO_DERIVATIVES'
                  ))
                )
              ORDER BY q.gbif_id
              ON CONFLICT (gbif_id) DO UPDATE SET
                taxon_id = excluded.taxon_id, species_taxon_id = excluded.species_taxon_id,
                event_date = excluded.event_date, event_time = coalesce(excluded.event_time, observation.event_time),
                recorded_by = coalesce(excluded.recorded_by, observation.recorded_by),
                decimal_latitude = excluded.decimal_latitude, decimal_longitude = excluded.decimal_longitude,
                country_code = excluded.country_code, locality = coalesce(excluded.locality, observation.locality),
                institution_code = coalesce(excluded.institution_code, observation.institution_code),
                source_url = coalesce(excluded.source_url, observation.source_url)
              WHERE observation.dataset_id = excluded.dataset_id
                AND coalesce(observation.species_taxon_id, observation.taxon_id) = excluded.species_taxon_id
              RETURNING id, gbif_id, (xmax = 0) AS inserted, species_taxon_id
            )
            INSERT INTO dwca_written(id,gbif_id,inserted,species_taxon_id) SELECT id, gbif_id, inserted, species_taxon_id FROM upserted
            """.trimIndent(),
        ).params(block).update()
        jdbc.sql(
            """
            INSERT INTO dwca_enrichment_credit
            SELECT m.observation_id,m.url,min(m.license_rights_holder) FROM observation_media m
            JOIN dwca_written w ON w.id = m.observation_id
            GROUP BY m.observation_id,m.url HAVING count(DISTINCT m.license_rights_holder) = 1
            """.trimIndent(),
        ).update()
        // An occurrence with an unreadable line keeps its stored media: the archive is not a complete list for it.
        jdbc.sql(
            """
            DELETE FROM observation_media m USING dwca_written w
            WHERE m.observation_id = w.id
              AND m.license_type <> 'NO_DERIVATIVES'
              AND NOT EXISTS (SELECT FROM dwca_rejected_media r WHERE r.gbif_id = w.gbif_id)
            """.trimIndent(),
        ).update()
        // A photo kept because of a damaged line still takes the rights its readable line states.
        jdbc.sql(
            """
            UPDATE observation_media m SET license_type = q.license_type,
              license_rights_holder = coalesce(q.rights_holder, m.license_rights_holder),
              created_date = coalesce(q.created_date, m.created_date)
            FROM dwca_written w JOIN dwca_enrichment_media q USING(gbif_id)
            WHERE m.observation_id = w.id AND m.url = q.url
              AND (m.license_type <> 'NO_DERIVATIVES' OR q.declared_license)
              AND NOT EXISTS (SELECT FROM observation_media_permanent_denial denied WHERE denied.gbif_id = w.gbif_id AND denied.url = m.url)
            """.trimIndent(),
        ).update()
        val media = jdbc.sql(
            """
            INSERT INTO observation_media(observation_id, type, url, license_type, license_rights_holder, created_date)
            SELECT w.id, 'STILL_IMAGE', m.url, m.license_type, coalesce(m.rights_holder,c.rights_holder), m.created_date
            FROM dwca_written w JOIN dwca_enrichment_media m USING(gbif_id)
            LEFT JOIN dwca_enrichment_credit c ON c.observation_id = w.id AND c.url = m.url
            WHERE NOT EXISTS (SELECT FROM observation_media_permanent_denial denied WHERE denied.gbif_id = w.gbif_id AND denied.url = m.url)
              AND NOT EXISTS (SELECT FROM observation_media kept WHERE kept.observation_id = w.id AND kept.url = m.url)
            ORDER BY w.id, m.line
            """.trimIndent(),
        ).update()
        insertNdMarkers("dwca_written")
        checkLease(lease)
        jdbc.sql(
            """
            UPDATE gbif_batch_species SET last_gbif_id = :through, written_media = written_media + :media,
              importable_count = importable_count + (SELECT count(*) FROM dwca_written),
              added_count = added_count + (SELECT count(*) FROM dwca_written WHERE inserted)
            WHERE batch_id = :batch AND species_id = :species
            """.trimIndent(),
        ).params(lease.params() + mapOf("species" to species, "through" to through, "media" to media)).update().also(::requireLease)
        jdbc.sql("UPDATE species_enrichment SET batch_media_revision = batch_media_revision + 1 WHERE species_id = :species")
            .param("species", species).update()
        checkLease(lease)
    }

    private fun fingerprint(species: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        connection.prepareStatement(
            """
            SELECT datum FROM (
              SELECT o.gbif_id, 0 AS kind, '' AS url,
                (to_jsonb(o) - 'line' - 'hinted_member' - 'basis_of_record' - 'species_hint')::text AS datum
              FROM dwca_enrichment_occurrence o WHERE o.member = ?
              UNION ALL
              SELECT m.gbif_id, 1, m.url, (to_jsonb(m) - 'line' - 'declared_license')::text
              FROM dwca_enrichment_media m JOIN dwca_enrichment_occurrence o USING(gbif_id) WHERE o.member = ?
              UNION ALL
              SELECT m.gbif_id, 2, m.url, to_jsonb(m)::text FROM dwca_enrichment_denied m
              JOIN dwca_enrichment_occurrence o USING(gbif_id) WHERE o.member = ?
            ) projection ORDER BY gbif_id,kind,url
            """.trimIndent(),
        ).use { query ->
            query.fetchSize = 500
            query.setString(1, species)
            query.setString(2, species)
            query.setString(3, species)
            query.executeQuery().use { rows ->
                while (rows.next()) {
                    digest.update(rows.getString(1).toByteArray())
                    digest.update(0.toByte())
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun recordFailure(lease: BatchLease, species: String) {
        lockSpecies(lease, species)
        val failures = jdbc.sql(
            """
            UPDATE gbif_batch_species SET import_attempts = import_attempts + 1,
              import_next_attempt_at = clock_timestamp() +
                CASE import_attempts WHEN 0 THEN interval '1 minute' WHEN 1 THEN interval '5 minutes' ELSE interval '15 minutes' END
            WHERE batch_id = :batch AND species_id = :species RETURNING import_attempts
            """.trimIndent(),
        ).params(lease.params() + ("species" to species)).query(Int::class.javaObjectType).single()
        if (failures >= 4) {
            finishSpecies(lease, species, ImportOutcome(EnrichmentOutcome.FAILED, EnrichmentReason.IMPORT_FAILURE, deficit(lease, species)))
        } else {
            checkLease(lease)
            connection.commit()
        }
    }

    private fun deficit(lease: BatchLease, species: String) =
        speciesCoverage(jdbc, listOf(species)).getValue(species).deficit(lease.target)

    private fun finishSpecies(
        lease: BatchLease,
        species: String,
        result: ImportOutcome,
        coverage: SpeciesCoverage = speciesCoverage(jdbc, listOf(species)).getValue(species),
    ) {
        val params = lease.params() + mapOf(
            "species" to species, "outcome" to result.outcome.name, "reason" to result.reason?.name,
            "observations" to coverage.observations, "deficit" to result.deficit,
        )
        jdbc.sql(
            """
            UPDATE gbif_batch_species SET outcome = :outcome, reason = :reason, finished_at = clock_timestamp(),
              final_observations = :observations, deficit = :deficit
            WHERE batch_id = :batch AND species_id = :species
            """.trimIndent(),
        ).params(params).update().also(::requireLease)
        jdbc.sql(
            """
            UPDATE species_enrichment SET batch_id = CASE
                WHEN CAST(:reason AS varchar) IN ('ARCHIVE_MISMATCH','IMPORT_FAILURE') THEN :batch ELSE NULL END,
              batch_outcome = :outcome, batch_reason = :reason,
              batch_finished_at = clock_timestamp(), batch_eligible_at = clock_timestamp() +
                CASE WHEN CAST(:outcome AS varchar) = 'FAILED' THEN interval '1 hour' ELSE interval '30 days' END
            WHERE species_id = :species AND batch_id = :batch
            """.trimIndent(),
        ).params(params).update().also(::requireLease)
        checkLease(lease)
        connection.commit()
        log.atInfo {
            message = "GBIF enrichment batch finished a species"
            fields(
                LogFields.BATCH_ID to lease.id,
                LogFields.SPECIES to species,
                "outcome" to result.outcome,
                "observations" to coverage.observations,
                "deficit" to result.deficit,
            )
        }
    }

    private fun lockSpecies(lease: BatchLease, species: String) {
        assertLease(lease)
        jdbc.sql("SELECT species_id FROM species_enrichment WHERE species_id = :species AND batch_id = :batch FOR UPDATE")
            .params(lease.params() + ("species" to species)).query(String::class.java).optional().isPresent
            .let { check(it) { "GBIF enrichment batch no longer owns its member" } }
    }

    private fun assertLease(lease: BatchLease) {
        val locked = jdbc.sql(
            """
            WITH locked AS MATERIALIZED (
              SELECT id, lease_until FROM gbif_batch
              WHERE id = :batch AND lease_token = :token AND state = 'IMPORTING' FOR UPDATE
            )
            SELECT id FROM locked WHERE lease_until > clock_timestamp()
            """.trimIndent(),
        )
            .params(lease.params()).query(UUID::class.java).optional().isPresent
        check(locked) { "GBIF enrichment batch lease lost" }
    }

    private fun checkLease(lease: BatchLease) {
        val stillOwned = jdbc.sql("SELECT EXISTS(SELECT FROM gbif_batch WHERE $OWNED)")
            .params(lease.params()).query(Boolean::class.javaObjectType).single()
        check(stillOwned) { "GBIF enrichment batch lease expired" }
    }

    private fun requireLease(rows: Int) = check(rows == 1) { "GBIF enrichment batch lease or member lost" }
    private fun BatchLease.params() = mapOf("batch" to id, "token" to token)

    private companion object {
        const val OWNED = "id = :batch AND lease_token = :token AND lease_until > clock_timestamp() AND state = 'IMPORTING'"
    }
}
