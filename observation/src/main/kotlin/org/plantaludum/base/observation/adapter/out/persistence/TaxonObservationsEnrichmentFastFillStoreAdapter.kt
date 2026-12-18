package org.plantaludum.base.observation.adapter.out.persistence

import org.plantaludum.base.observation.application.port.out.FastFillLease
import org.plantaludum.base.observation.application.port.out.FastFillOutcome
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentFastFillStorePort
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.SpeciesCoverage
import org.plantaludum.common.ext.withContextIO
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.UUID

/**
 * The rapid lane: one GBIF search page at a time for the whole deployment, so that an interactive
 * quiz gets images long before the batch download ends. The advisory lock makes the claim and the
 * pacing check atomic across replicas. A page is dropped when the species' media revision changed
 * during the search, because its deficit was computed against images that are no longer current.
 */
internal class TaxonObservationsEnrichmentFastFillStoreAdapter(
    private val jdbc: JdbcClient,
    transactionManager: PlatformTransactionManager,
) : TaxonObservationsEnrichmentFastFillStorePort {
    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun claim(): FastFillLease? = withContextIO {
        transaction.execute {
            jdbc.sql("SELECT pg_advisory_xact_lock(661002)").query { _, _ -> Unit }.single()
            jdbc.sql(
                """
                WITH due AS (
                  SELECT species_id FROM species_enrichment
                  WHERE fast_next_action_at <= clock_timestamp()
                    AND NOT EXISTS (
                      SELECT FROM species_enrichment p WHERE p.fast_last_get_at > clock_timestamp() - interval '350 milliseconds'
                        OR p.fast_pace_until > clock_timestamp()
                    )
                    AND ((fast_state = 'RUNNING' AND fast_lease_until <= clock_timestamp()) OR
                         (fast_state = 'READY' AND NOT EXISTS (SELECT FROM species_enrichment WHERE fast_state = 'RUNNING')))
                  ORDER BY fast_next_action_at, species_id
                  FOR UPDATE SKIP LOCKED LIMIT 1
                )
                UPDATE species_enrichment s SET fast_state = 'RUNNING', fast_lease_token = :token,
                  fast_lease_until = clock_timestamp() + interval '60 seconds'
                FROM due WHERE s.species_id = due.species_id
                RETURNING s.species_id, s.fast_lease_token, s.fast_offset, s.batch_media_revision
                """.trimIndent(),
            ).param("token", UUID.randomUUID()).query { row, _ ->
                FastFillLease(row.getString(1), row.getObject(2, UUID::class.java), row.getInt(3), row.getLong(4))
            }.optional().orElse(null)
        }
    }

    override suspend fun renew(lease: FastFillLease): Boolean = withContextIO {
        jdbc.sql(
            """
            WITH locked AS MATERIALIZED (
              SELECT species_id, fast_lease_until FROM species_enrichment
              WHERE species_id = :species AND fast_lease_token = :token FOR UPDATE
            )
            UPDATE species_enrichment SET fast_lease_until = clock_timestamp() + interval '60 seconds'
            WHERE species_id IN (SELECT species_id FROM locked WHERE fast_lease_until > clock_timestamp())
            """.trimIndent(),
        )
            .params(lease.params()).update() == 1
    }

    override suspend fun needsSearch(lease: FastFillLease): Boolean = withOwned(lease) {
        val coverage = coverage(lease)
        val outcome = when {
            !coverage.needsFastFill() -> FastFillOutcome.REACHED
            lease.offset >= SEARCH_CAP -> FastFillOutcome.LIMITED
            else -> null
        }
        if (outcome != null) {
            finishPage(lease, outcome, lease.offset, coverage.media)
            false
        } else {
            jdbc.sql("UPDATE species_enrichment SET fast_last_get_at = clock_timestamp() WHERE $OWNED")
                .params(lease.params()).update().also(::requireLease)
            true
        }
    } ?: false

    override suspend fun apply(lease: FastFillLease, page: RawOccurrencePage) {
        withOwned(lease) { revision ->
            val initial = coverage(lease)
            if (revision != lease.mediaRevision) {
                val outcome = if (initial.needsFastFill()) FastFillOutcome.READY else FastFillOutcome.REACHED
                finishPage(lease, outcome, lease.offset, initial.media)
                return@withOwned
            }
            recordDiagnostics(lease.species, "STATUS", page.rawStatuses)
            recordDiagnostics(lease.species, "REJECT", page.rejects)
            lockOccurrenceIds(jdbc, page.observations.map { it.gbifRef.gbifId })
            page.observations.forEach { markRestrictedPhotos(lease.species, it) }
            val missing = (SpeciesCoverage.FAST_MEDIA_TARGET - coverage(lease).media).coerceAtLeast(0).toInt()
            var inserted = 0
            for (record in page.observations) {
                if (inserted == missing) break
                inserted += appendMedia(lease.species, record, missing - inserted)
                markRestrictedPhotos(lease.species, record)
            }
            val latest = coverage(lease)
            val nextOffset = (lease.offset + page.rawSize).coerceAtMost(SEARCH_CAP)
            val outcome = when {
                !latest.needsFastFill() -> FastFillOutcome.REACHED
                page.endOfRecords || page.rawSize == 0 -> FastFillOutcome.EXHAUSTED
                nextOffset >= SEARCH_CAP -> FastFillOutcome.LIMITED
                else -> FastFillOutcome.READY
            }
            finishPage(lease, outcome, nextOffset, latest.media, inserted)
        }
    }

    private fun recordDiagnostics(species: String, dimension: String, counts: Map<String, Int>) {
        counts.forEach { (value, count) ->
            jdbc.sql(
                """
                INSERT INTO taxon_observations_enrichment_fast_diagnostic(species_id, dimension, value, records)
                VALUES (:species, :dimension, :value, :count)
                ON CONFLICT (species_id, dimension, value)
                DO UPDATE SET records = taxon_observations_enrichment_fast_diagnostic.records + excluded.records
                """.trimIndent(),
            ).params(mapOf("species" to species, "dimension" to dimension, "value" to value, "count" to count)).update()
        }
    }

    override suspend fun fail(lease: FastFillLease, retryAfter: Duration?) {
        withOwned(lease) {
            finishPage(
                lease, FastFillOutcome.FAILED, lease.offset, coverage(lease).media,
                pace = retryAfter?.takeUnless { it.isNegative },
            )
        }
    }

    override suspend fun release(lease: FastFillLease) {
        withOwned(lease) {
            finishPage(lease, FastFillOutcome.READY, lease.offset, coverage(lease).media)
        }
    }

    private fun markRestrictedPhotos(species: String, record: Observation) {
        val urls = record.media.filter { it.license.type == LicenseType.NO_DERIVATIVES }.map { it.url.value }
        val dataset = record.gbifRef.datasetKey ?: return
        if (urls.isEmpty() || record.speciesTaxonId?.value != species) return
        jdbc.sql(
            """
            UPDATE observation_media m SET license_type = 'NO_DERIVATIVES'
            FROM observation o JOIN gbif_observation_dataset d ON d.id = o.dataset_id
            WHERE m.observation_id = o.id AND o.gbif_id = :gbifId AND d.dataset_key = :dataset
              AND coalesce(o.species_taxon_id,o.taxon_id) = :species AND m.url IN (:urls)
              AND m.license_type NOT IN ('NO_DERIVATIVES','ALL_RIGHTS_RESERVED')
            """.trimIndent(),
        ).params(mapOf("gbifId" to record.gbifRef.gbifId, "dataset" to dataset, "species" to species, "urls" to urls)).update()
        jdbc.sql(
            """
            INSERT INTO observation_media(observation_id, type, url, license_type)
            SELECT o.id, 'STILL_IMAGE', nd.url, 'NO_DERIVATIVES'
            FROM observation o JOIN gbif_observation_dataset d ON d.id = o.dataset_id
            CROSS JOIN unnest(CAST(:urls AS varchar[])) AS nd(url)
            WHERE o.gbif_id = :gbifId AND d.dataset_key = :dataset AND coalesce(o.species_taxon_id,o.taxon_id) = :species
              AND NOT EXISTS (SELECT FROM observation_media m WHERE m.observation_id = o.id AND m.url = nd.url)
              AND NOT EXISTS (SELECT FROM observation_media_permanent_denial blocked WHERE blocked.gbif_id = o.gbif_id AND blocked.url = nd.url)
            """.trimIndent(),
        ).params(mapOf("gbifId" to record.gbifRef.gbifId, "dataset" to dataset, "species" to species, "urls" to urls.distinct().sqlArray())).update()
    }

    private fun appendMedia(species: String, record: Observation, maximum: Int): Int {
        val dataset = record.gbifRef.datasetKey ?: return 0
        if (record.speciesTaxonId?.value != species) return 0
        val denied = jdbc.sql("SELECT url FROM observation_media_permanent_denial WHERE gbif_id = :gbifId")
            .param("gbifId", record.gbifRef.gbifId).query { row, _ -> row.getString(1) }.list().toHashSet()
        val images = record.reusableImages().distinctBy { it.url.value }.filterNot { it.url.value in denied }
        if (images.isEmpty()) return 0
        val datasetId = datasetId(dataset)
        val parentArgs = mapOf("gbifId" to record.gbifRef.gbifId, "species" to species, "dataset" to datasetId)
        val existing = jdbc.sql(
            """
            SELECT id FROM observation WHERE gbif_id = :gbifId
              AND dataset_id = :dataset AND coalesce(species_taxon_id,taxon_id) = :species FOR UPDATE
            """.trimIndent(),
        ).params(parentArgs).query(Long::class.javaObjectType).optional().orElse(null)
        val id = existing ?: insertParent(record, parentArgs) ?: jdbc.sql(
            """
            SELECT id FROM observation WHERE gbif_id = :gbifId
              AND dataset_id = :dataset AND coalesce(species_taxon_id,taxon_id) = :species FOR UPDATE
            """.trimIndent(),
        ).params(parentArgs).query(Long::class.javaObjectType).optional().orElse(null) ?: return 0
        val alreadyKnown = jdbc.sql(
            """
            SELECT url, bool_and(license_type = 'NO_DERIVATIVES') AS only_nd
            FROM observation_media WHERE observation_id = :id GROUP BY url
            """.trimIndent(),
        )
            .param("id", id).query { row, _ -> row.getString(1) to row.getBoolean(2) }.list().toMap()
        val additions = images.asSequence().filter {
            it.url.value !in alreadyKnown || alreadyKnown[it.url.value] == true && it.hasDeclaredLicense
        }.take(maximum)
        return additions.sumOf { image ->
            if (alreadyKnown[image.url.value] == true) {
                jdbc.sql("DELETE FROM observation_media WHERE observation_id = :id AND url = :url AND license_type = 'NO_DERIVATIVES'")
                    .param("id", id).param("url", image.url.value).update()
            }
            insertImage(id, image)
        }
    }

    private fun datasetId(dataset: String): Int {
        addDatasetKey(jdbc, dataset)
        return jdbc.sql("SELECT id FROM gbif_observation_dataset WHERE dataset_key = :key")
            .param("key", dataset).query(Int::class.javaObjectType).single()
    }

    private fun insertParent(record: Observation, parentArgs: Map<String, Any>): Long? = jdbc.sql(
        """
        INSERT INTO observation(taxon_id, species_taxon_id, gbif_id, dataset_id, event_date, event_time, recorded_by,
          decimal_latitude, decimal_longitude, country_code, locality, institution_code, source_url)
        VALUES (:taxon,:species,:gbifId,:dataset,:eventDate,:eventTime,:recordedBy,:lat,:lon,:country,:locality,:institution,:url)
        ON CONFLICT (gbif_id) DO NOTHING RETURNING id
        """.trimIndent(),
    ).params(parentArgs + mapOf(
        "taxon" to record.taxonId.value, "eventDate" to record.eventDate, "eventTime" to record.eventTime,
        "recordedBy" to record.recordedBy, "lat" to record.location.decimalLatitude, "lon" to record.location.decimalLongitude,
        "country" to record.location.countryCode, "locality" to record.location.locality,
        "institution" to record.gbifRef.institutionCode, "url" to record.gbifRef.sourceUrl,
    )).query(Long::class.javaObjectType).optional().orElse(null)

    private fun insertImage(id: Long, image: MediaItem): Int = jdbc.sql(
        """
        INSERT INTO observation_media(observation_id, type, url, license_type, license_rights_holder, created_date)
        VALUES (:id,'STILL_IMAGE',:url,:license,:rights,:date)
        """.trimIndent(),
    ).params(mapOf(
        "id" to id, "url" to image.url.value, "license" to image.license.type.name,
        "rights" to image.license.rightsHolder, "date" to image.createdDate,
    )).update()

    /** One update per transaction: a second one re-checks the batch foreign key and can deadlock with the import. */
    private fun finishPage(
        lease: FastFillLease, outcome: FastFillOutcome, offset: Int, media: Long, inserted: Int = 0, pace: Duration? = null,
    ) {
        jdbc.sql(
            """
            UPDATE species_enrichment SET fast_state = :state, fast_offset = :offset, fast_final_media = :media,
              fast_added_media = fast_added_media + :inserted, fast_lease_token = NULL, fast_lease_until = NULL,
              fast_next_action_at = CASE WHEN CAST(:state AS varchar) = 'READY' THEN clock_timestamp() END,
              fast_finished_at = CASE WHEN CAST(:state AS varchar) <> 'READY' THEN clock_timestamp() END,
              fast_last_get_at = CASE WHEN fast_last_get_at IS NULL THEN NULL ELSE clock_timestamp() END,
              fast_pace_until = CASE WHEN CAST(:pace AS bigint) IS NULL THEN fast_pace_until
                ELSE clock_timestamp() + CAST(:pace AS bigint) * interval '1 second' END
            WHERE $OWNED
            """.trimIndent(),
        ).params(lease.params() + mapOf("state" to outcome.name, "offset" to offset, "media" to media, "inserted" to inserted, "pace" to pace?.toSeconds()))
            .update().also(::requireLease)
    }

    private suspend fun <T> withOwned(lease: FastFillLease, action: (Long) -> T): T? = withContextIO {
        transaction.execute {
            val version = jdbc.sql("SELECT batch_media_revision FROM species_enrichment WHERE $OWNED FOR UPDATE")
                .params(lease.params()).query(Long::class.javaObjectType).optional().orElse(null)
                ?: return@execute null
            action(version)
        }
    }

    private fun coverage(lease: FastFillLease) = speciesCoverage(jdbc, listOf(lease.species)).getValue(lease.species)
    private fun FastFillLease.params() = mapOf("species" to species, "token" to token)
    private fun requireLease(rows: Int) = check(rows == 1) { "Fast quiz media lease expired before commit" }

    private companion object {
        const val SEARCH_CAP = 100_000
        const val OWNED = "species_id = :species AND fast_lease_token = :token AND fast_lease_until > clock_timestamp()"
    }
}

/**
 * Serialises the writers of one occurrence, including one that does not exist yet and so has no row
 * to lock. Ids share 256 buckets because one lock per id would exhaust the lock table on a large
 * block; the sorted order prevents a deadlock between two writers.
 */
internal fun lockOccurrenceIds(jdbc: JdbcClient, ids: List<Long>) {
    if (ids.isEmpty()) return
    jdbc.sql(
        """
        SELECT pg_advisory_xact_lock(locked.bucket)
        FROM (SELECT DISTINCT -1 - (unnest(CAST(:ids AS bigint[])) % 256) AS bucket ORDER BY bucket) locked
        """.trimIndent(),
    ).param("ids", org.springframework.jdbc.support.SqlArrayValue("bigint", *ids.toTypedArray()))
        .query { _, _ -> Unit }.list()
}
