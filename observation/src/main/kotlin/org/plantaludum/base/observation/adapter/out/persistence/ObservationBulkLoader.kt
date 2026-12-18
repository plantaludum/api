package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.ObservationLoadSession
import org.plantaludum.base.observation.application.port.out.ObservationMergeCounts
import org.plantaludum.base.observation.application.port.out.StagedMedia
import org.plantaludum.base.observation.application.port.out.StagedOccurrence
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.postgresql.PGConnection
import org.postgresql.copy.CopyIn
import java.io.ByteArrayOutputStream
import java.sql.Connection
import javax.sql.DataSource

/**
 * Loads observations through session temporary tables filled with `COPY`, then merges them into
 * `observation` and `observation_media` in batches of file lines, each committed on its own. A run
 * interrupted after some batches leaves those batches written; a second run upserts on `gbif_id`,
 * so it writes the same rows again without duplicates and keeps the observation ids (and thus the
 * quiz pins).
 *
 * The secondary indexes stay in place: the merge deletes the media of each batch by
 * `observation_id`, which needs its index, and the batches commit separately.
 */
internal class ObservationBulkLoader(
    private val dataSource: DataSource,
) : ObservationBulkLoadPort {

    private val log by LoggerDelegate()

    override suspend fun <T> load(block: suspend (ObservationLoadSession) -> Either<WorkflowError, T>): Either<WorkflowError, T> = withContextIO {
        try {
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                val session = Session(connection)
                try {
                    val result = block(session)
                    if (result.isRight()) connection.commit() else {
                        session.abort()
                        connection.rollback()
                    }
                    result
                } catch (ex: Throwable) {
                    runCatching { session.abort() }
                    connection.rollback()
                    throw ex
                } finally {
                    runCatching { session.dropStaging() }
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            log.warn("DWCA load failed: {}", ex.message)
            ServerError("DWCA load failed: ${ex.message}").left()
        }
    }

    private inner class Session(private val connection: Connection) : ObservationLoadSession {
        private var line = 0L
        private val occurrences = Copy(connection, "COPY dwca_occurrence FROM STDIN")
        private val media = Copy(connection, "COPY dwca_media FROM STDIN")
        private val rejected = Copy(connection, "COPY dwca_rejected_media FROM STDIN")
        private var current: Copy? = null

        init {
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TEMP TABLE dwca_occurrence (
                        line BIGINT, gbif_id BIGINT, taxon_key VARCHAR(64), accepted_taxon_key VARCHAR(64), dataset_key TEXT,
                        event_date DATE, event_time TIME, recorded_by TEXT, decimal_latitude DOUBLE PRECISION,
                        decimal_longitude DOUBLE PRECISION, country_code TEXT, locality TEXT, institution_code TEXT,
                        source_url TEXT, license_type VARCHAR(30), occurrence_status TEXT, basis_of_record TEXT, species_hint TEXT
                    )
                    """.trimIndent()
                )
                statement.execute(
                    "CREATE TEMP TABLE dwca_media (line BIGINT, gbif_id BIGINT, url TEXT, license_type VARCHAR(30), rights_holder TEXT, created_date DATE, recovered BOOLEAN)"
                )
                statement.execute("CREATE TEMP TABLE dwca_rejected_media (gbif_id BIGINT, url TEXT)")
                statement.execute("CREATE TEMP TABLE dwca_taxon (taxon_key VARCHAR(64) PRIMARY KEY, species_key VARCHAR(32))")
                statement.execute(
                    "CREATE TEMP TABLE dwca_written (id BIGINT, gbif_id BIGINT, inserted BOOLEAN, species_taxon_id VARCHAR(32), source_license VARCHAR(30))",
                )
            }
        }

        // A connection carries one COPY at a time: the driver blocks for good on a second one, so
        // the stream in progress is finished before another one writes.
        private fun staging(stream: Copy): Copy {
            if (stream !== current) {
                current?.end()
                current = stream
            }
            return stream
        }

        override fun stageOccurrence(occurrence: StagedOccurrence) {
            staging(occurrences).write(
                (++line).toString(), occurrence.gbifId.toString(), occurrence.taxonKey, occurrence.acceptedTaxonKey,
                occurrence.datasetKey, occurrence.eventDate?.toString(), occurrence.eventTime?.toString(), occurrence.recordedBy,
                occurrence.decimalLatitude?.toString(), occurrence.decimalLongitude?.toString(), occurrence.countryCode,
                occurrence.locality, occurrence.institutionCode, occurrence.sourceUrl, occurrence.licenseType, occurrence.occurrenceStatus,
                occurrence.basisOfRecord,
                occurrence.speciesHint,
            )
        }

        override fun stageMedia(media: StagedMedia) {
            staging(this.media).write(
                (++line).toString(), media.gbifId.toString(), media.url, media.licenseType, media.rightsHolder, media.createdDate?.toString(),
                media.recoveredFromMalformedLine.toString(),
            )
        }

        override fun rejectMedia(gbifId: Long, url: String?) {
            staging(rejected).write(gbifId.toString(), url)
        }

        override fun endStaging() {
            occurrences.end()
            media.end()
            rejected.end()
            connection.createStatement().use { statement ->
                statement.execute("CREATE INDEX ON dwca_occurrence (line)")
                statement.execute("CREATE INDEX ON dwca_occurrence (gbif_id)")
                statement.execute("CREATE INDEX ON dwca_media (gbif_id, line)")
                statement.execute("ANALYZE dwca_occurrence")
                statement.execute("ANALYZE dwca_media")
            }
            connection.commit()
        }

        override fun sampleTaxonKeys(count: Int): List<String> =
            connection.prepareStatement("SELECT taxon_key FROM dwca_occurrence WHERE taxon_key IS NOT NULL ORDER BY line LIMIT ?").use { ps ->
                ps.setInt(1, count)
                ps.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }

        override fun distinctTaxonKeys(batchSize: Int, onBatch: (List<String>) -> Unit) {
            connection.prepareStatement(
                """
                SELECT key FROM (
                    SELECT taxon_key AS key FROM dwca_occurrence WHERE taxon_key IS NOT NULL
                    UNION
                    SELECT accepted_taxon_key FROM dwca_occurrence WHERE accepted_taxon_key IS NOT NULL
                ) keys ORDER BY key
                """.trimIndent()
            ).use { ps ->
                ps.fetchSize = batchSize
                ps.executeQuery().use { rows ->
                    val batch = ArrayList<String>(batchSize)
                    while (rows.next()) {
                        batch += rows.getString(1)
                        if (batch.size == batchSize) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                    if (batch.isNotEmpty()) onBatch(batch.toList())
                }
            }
        }

        override fun stageKnownTaxa(speciesByTaxon: Map<String, String?>) {
            if (speciesByTaxon.isEmpty()) return
            val copy = Copy(connection, "COPY dwca_taxon FROM STDIN")
            speciesByTaxon.forEach { (taxon, species) -> copy.write(taxon, species) }
            copy.end()
        }

        override fun mergeTaxonObservationsEnrichmentBatch(
            lease: BatchLease,
            datasetKey: String?,
            acceptedLicenses: Set<String>,
            malformedRows: Long,
            malformedMedia: Long,
        ): Either<WorkflowError, Unit> =
            TaxonObservationsEnrichmentDwcaMerger(connection).merge(lease, datasetKey, acceptedLicenses, malformedRows, malformedMedia)

        override fun merge(batchSize: Int, acceptedLicenses: Set<String>): Either<WorkflowError, ObservationMergeCounts> {
            connection.commit()
            val licenses = acceptedLicenses.joinToString(",") { "'${it.replace("'", "''")}'" }
            val sql = Sql(connection)
            sql.execute("ANALYZE dwca_taxon")
            val unknownTaxon = sql.long(
                """
                SELECT count(*) FROM dwca_occurrence o
                WHERE NOT EXISTS (SELECT 1 FROM dwca_taxon k WHERE k.taxon_key = o.taxon_key)
                  AND NOT EXISTS (SELECT 1 FROM dwca_taxon k WHERE k.taxon_key = o.accepted_taxon_key)
                """.trimIndent()
            )
            val withoutMedia = sql.long(
                """
                SELECT count(*) FROM dwca_occurrence o
                WHERE (EXISTS (SELECT 1 FROM dwca_taxon k WHERE k.taxon_key = o.taxon_key)
                       OR EXISTS (SELECT 1 FROM dwca_taxon k WHERE k.taxon_key = o.accepted_taxon_key))
                  AND NOT EXISTS (
                      SELECT 1 FROM dwca_media m
                      WHERE m.gbif_id = o.gbif_id AND coalesce(m.license_type, o.license_type) IN ($licenses)
                  )
                """.trimIndent()
            )
            sql.execute(
                """
                INSERT INTO gbif_observation_dataset (dataset_key)
                SELECT DISTINCT dataset_key FROM dwca_occurrence o WHERE length(dataset_key) <= 36
                  AND NOT EXISTS (SELECT FROM gbif_observation_dataset d WHERE d.dataset_key = o.dataset_key)
                ON CONFLICT (dataset_key) DO NOTHING
                """.trimIndent()
            )
            connection.commit()
            val lastLine = sql.long("SELECT coalesce(max(line), 0) FROM dwca_occurrence")
            var inserted = 0L
            var updated = 0L
            var mediaWritten = 0L
            var withoutSpecies = 0L
            var from = 1L
            while (from <= lastLine) {
                val to = from + batchSize - 1
                sql.execute(
                    """
                    WITH affected AS (
                      SELECT DISTINCT CASE WHEN k1.taxon_key IS NOT NULL THEN k1.species_key ELSE k2.species_key END AS id
                      FROM dwca_occurrence o
                      LEFT JOIN dwca_taxon k1 ON k1.taxon_key = o.taxon_key
                      LEFT JOIN dwca_taxon k2 ON k2.taxon_key = o.accepted_taxon_key
                      WHERE o.line BETWEEN ? AND ?
                    ), locked AS MATERIALIZED (
                      SELECT s.species_id FROM species_enrichment s JOIN affected a ON a.id = s.species_id
                      ORDER BY s.species_id FOR UPDATE OF s
                    )
                    UPDATE species_enrichment s SET batch_media_revision = batch_media_revision + 1
                    FROM locked WHERE locked.species_id = s.species_id
                    """.trimIndent(),
                    from, to,
                )
                sql.execute("TRUNCATE dwca_written")
                sql.execute(
                    """
                    SELECT pg_advisory_xact_lock(locked.bucket)
                    FROM (SELECT DISTINCT -1 - (gbif_id % 256) AS bucket FROM dwca_occurrence WHERE line BETWEEN ? AND ? ORDER BY bucket) locked
                    """.trimIndent(),
                    from, to,
                )
                sql.execute(
                    """
                    SELECT p.id FROM observation p
                    WHERE p.gbif_id IN (SELECT o.gbif_id FROM dwca_occurrence o WHERE o.line BETWEEN ? AND ?)
                    ORDER BY p.gbif_id FOR UPDATE
                    """.trimIndent(),
                    from, to,
                )
                sql.execute(
                    """
                    INSERT INTO observation_media_permanent_denial(gbif_id,url)
                    SELECT o.gbif_id,m.url FROM dwca_occurrence o JOIN dwca_media m USING(gbif_id)
                    WHERE o.line BETWEEN ? AND ? AND coalesce(m.license_type,o.license_type) = 'ALL_RIGHTS_RESERVED'
                    UNION
                    SELECT p.gbif_id,m.url FROM observation p JOIN observation_media m ON m.observation_id = p.id
                    WHERE m.license_type = 'ALL_RIGHTS_RESERVED'
                      AND p.gbif_id IN (SELECT o.gbif_id FROM dwca_occurrence o WHERE o.line BETWEEN ? AND ?)
                    ON CONFLICT DO NOTHING
                    """.trimIndent(),
                    from, to, from, to,
                )
                sql.execute(
                    """
                    DELETE FROM observation_media m USING observation p, observation_media_permanent_denial denied
                    WHERE p.id = m.observation_id AND denied.gbif_id = p.gbif_id AND denied.url = m.url
                      AND p.gbif_id IN (SELECT o.gbif_id FROM dwca_occurrence o WHERE o.line BETWEEN ? AND ?)
                    """.trimIndent(),
                    from, to,
                )
                sql.execute(
                    """
                    UPDATE observation_media stored SET license_type = 'NO_DERIVATIVES'
                    FROM observation p
                    WHERE p.id = stored.observation_id AND stored.license_type NOT IN ('NO_DERIVATIVES','ALL_RIGHTS_RESERVED')
                      AND (p.gbif_id, stored.url) IN (
                        SELECT o.gbif_id, m.url FROM dwca_occurrence o JOIN dwca_media m USING(gbif_id)
                        WHERE o.line BETWEEN ? AND ? AND coalesce(m.license_type,o.license_type) = 'NO_DERIVATIVES'
                      )
                    """.trimIndent(),
                    from, to,
                )
                sql.execute(
                    """
                    WITH source AS (
                        SELECT DISTINCT ON (o.gbif_id) o.*, d.id AS dataset_id,
                               coalesce(k1.taxon_key, k2.taxon_key) AS exact_taxon,
                               CASE WHEN k1.taxon_key IS NOT NULL THEN k1.species_key ELSE k2.species_key END AS species
                        FROM dwca_occurrence o
                        LEFT JOIN dwca_taxon k1 ON k1.taxon_key = o.taxon_key
                        LEFT JOIN dwca_taxon k2 ON k2.taxon_key = o.accepted_taxon_key
                        LEFT JOIN gbif_observation_dataset d ON d.dataset_key = o.dataset_key
                        WHERE o.line BETWEEN ? AND ?
                          AND (k1.taxon_key IS NOT NULL OR k2.taxon_key IS NOT NULL)
                        ORDER BY o.gbif_id, o.line DESC
                    ), upserted AS (
                        INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, dataset_id, event_date, event_time, recorded_by,
                                                 decimal_latitude, decimal_longitude, country_code, locality, institution_code, source_url)
                        SELECT exact_taxon, species, gbif_id, dataset_id, event_date, event_time, recorded_by,
                               decimal_latitude, decimal_longitude, country_code, locality, institution_code, source_url
                        FROM source s WHERE EXISTS (
                            SELECT FROM dwca_media m WHERE m.gbif_id = s.gbif_id
                              AND coalesce(m.license_type,s.license_type) IN ($licenses)
                              AND (m.license_type IS NOT NULL OR NOT EXISTS (
                                SELECT FROM observation cached JOIN observation_media nd ON nd.observation_id = cached.id
                                WHERE cached.gbif_id = m.gbif_id AND nd.url = m.url AND nd.license_type = 'NO_DERIVATIVES'
                              ))
                              AND NOT EXISTS (
                                SELECT FROM dwca_media nd WHERE nd.gbif_id = m.gbif_id AND nd.url = m.url
                                  AND nd.license_type = 'NO_DERIVATIVES'
                              )
                              AND NOT EXISTS (
                                SELECT FROM observation_media_permanent_denial denied WHERE denied.gbif_id = m.gbif_id AND denied.url = m.url
                              )
                        ) ORDER BY gbif_id
                        ON CONFLICT (gbif_id) DO UPDATE SET
                            taxon_id = excluded.taxon_id,
                            species_taxon_id = excluded.species_taxon_id,
                            dataset_id = excluded.dataset_id,
                            event_date = excluded.event_date,
                            event_time = excluded.event_time,
                            recorded_by = excluded.recorded_by,
                            decimal_latitude = excluded.decimal_latitude,
                            decimal_longitude = excluded.decimal_longitude,
                            country_code = excluded.country_code,
                            locality = excluded.locality,
                            institution_code = excluded.institution_code,
                            source_url = excluded.source_url
                        RETURNING id, gbif_id, (xmax = 0) AS inserted, species_taxon_id
                    )
                    INSERT INTO dwca_written
                    SELECT u.id, u.gbif_id, u.inserted, u.species_taxon_id, s.license_type FROM upserted u JOIN source s USING(gbif_id)
                    """.trimIndent(),
                    from, to,
                )
                sql.execute(
                    """
                    DELETE FROM observation_media stored USING dwca_written w
                    WHERE stored.observation_id = w.id AND (
                      stored.license_type <> 'NO_DERIVATIVES' OR (
                        EXISTS (SELECT FROM dwca_media m WHERE m.gbif_id = w.gbif_id AND m.url = stored.url
                          AND m.license_type IN ($licenses))
                        AND NOT EXISTS (SELECT FROM dwca_media m WHERE m.gbif_id = w.gbif_id AND m.url = stored.url
                          AND m.license_type = 'NO_DERIVATIVES')
                      )
                    )
                    """.trimIndent(),
                )
                // The media keep the order of the file, so that an observation shows its first image first.
                mediaWritten += sql.update(
                    """
                    INSERT INTO observation_media (observation_id, type, url, license_type, license_rights_holder, created_date)
                    SELECT w.id, 'STILL_IMAGE', m.url, coalesce(m.license_type, w.source_license), m.rights_holder, m.created_date
                    FROM dwca_written w
                    JOIN dwca_media m ON m.gbif_id = w.gbif_id
                    WHERE coalesce(m.license_type, w.source_license) IN ($licenses)
                      AND NOT EXISTS (
                          SELECT FROM observation_media kept WHERE kept.observation_id = w.id AND kept.url = m.url
                            AND kept.license_type = 'NO_DERIVATIVES'
                      )
                      AND NOT EXISTS (
                          SELECT FROM dwca_media nd WHERE nd.gbif_id = m.gbif_id AND nd.url = m.url
                            AND nd.license_type = 'NO_DERIVATIVES'
                      )
                      AND NOT EXISTS (
                          SELECT FROM observation_media_permanent_denial denied WHERE denied.gbif_id = w.gbif_id AND denied.url = m.url
                      )
                    ORDER BY w.id, m.line
                    """.trimIndent()
                )
                sql.execute(
                    """
                    INSERT INTO observation_media(observation_id,type,url,license_type)
                    SELECT DISTINCT p.id, 'STILL_IMAGE', m.url, 'NO_DERIVATIVES'
                    FROM dwca_occurrence o JOIN dwca_media m USING(gbif_id) JOIN observation p USING(gbif_id)
                    WHERE o.line BETWEEN ? AND ? AND coalesce(m.license_type,o.license_type) = 'NO_DERIVATIVES'
                      AND NOT EXISTS (SELECT FROM observation_media stored WHERE stored.observation_id = p.id AND stored.url = m.url)
                      AND NOT EXISTS (SELECT FROM observation_media_permanent_denial d WHERE d.gbif_id = o.gbif_id AND d.url = m.url)
                    """.trimIndent(),
                    from, to,
                )
                inserted += sql.long("SELECT count(*) FROM dwca_written WHERE inserted")
                updated += sql.long("SELECT count(*) FROM dwca_written WHERE NOT inserted")
                withoutSpecies += sql.long("SELECT count(*) FROM dwca_written WHERE species_taxon_id IS NULL")
                connection.commit()
                log.info("DWCA: lines {} to {} merged", from, minOf(to, lastLine))
                from = to + 1
            }
            return Either.Right(
                ObservationMergeCounts(
                    unknownTaxon = unknownTaxon,
                    withoutMedia = withoutMedia,
                    inserted = inserted,
                    updated = updated,
                    mediaWritten = mediaWritten,
                    withoutSpecies = withoutSpecies,
                ),
            )
        }

        fun abort() {
            occurrences.cancel()
            media.cancel()
            rejected.cancel()
        }

        fun dropStaging() {
            connection.createStatement().use { statement ->
                statement.execute(
                    "DROP TABLE IF EXISTS dwca_occurrence, dwca_media, dwca_rejected_media, dwca_taxon, dwca_written, " +
                        "dwca_enrichment_rows, dwca_enrichment_occurrence, dwca_enrichment_media, dwca_enrichment_denied, dwca_enrichment_credit, dwca_enrichment_nd, dwca_enrichment_diagnostic",
                )
            }
            connection.commit()
        }
    }
}

/**
 * Writes rows to a `COPY … FROM STDIN` (text format) in 64 KiB chunks. The copy opens with the
 * first chunk; a stream without rows never opens one.
 */
private class Copy(private val connection: Connection, private val sql: String) {
    private var copy: CopyIn? = null
    private val buffer = ByteArrayOutputStream(CHUNK)

    fun write(vararg values: String?) {
        values.forEachIndexed { index, value ->
            if (index > 0) buffer.write('\t'.code)
            buffer.write(value?.escapeCopy()?.toByteArray(Charsets.UTF_8) ?: NULL)
        }
        buffer.write('\n'.code)
        if (buffer.size() >= CHUNK) flush()
    }

    fun end() {
        if (buffer.size() > 0) flush()
        copy?.takeIf { it.isActive }?.endCopy()
    }

    fun cancel() {
        buffer.reset()
        copy?.takeIf { it.isActive }?.cancelCopy()
    }

    private fun flush() {
        val active = copy?.takeIf { it.isActive } ?: connection.unwrap(PGConnection::class.java).copyAPI.copyIn(sql).also { copy = it }
        val bytes = buffer.toByteArray()
        active.writeToCopy(bytes, 0, bytes.size)
        buffer.reset()
    }

    private companion object {
        const val CHUNK = 64 * 1024
        val NULL = "\\N".toByteArray()
    }
}

/** Escapes a value for the text format of `COPY`: backslash, tab, newline and carriage return. */
private fun String.escapeCopy(): String =
    replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

private class Sql(private val connection: Connection) {
    fun execute(statement: String, vararg args: Long) {
        connection.prepareStatement(statement).use { ps ->
            args.forEachIndexed { index, arg -> ps.setLong(index + 1, arg) }
            ps.execute()
        }
    }

    fun update(statement: String): Long = connection.prepareStatement(statement).use { it.executeUpdate().toLong() }

    fun long(statement: String): Long = connection.prepareStatement(statement).use { ps ->
        ps.executeQuery().use { rows -> rows.next(); rows.getLong(1) }
    }
}
