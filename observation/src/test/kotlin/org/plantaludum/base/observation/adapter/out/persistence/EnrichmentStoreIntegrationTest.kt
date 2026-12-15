package org.plantaludum.base.observation.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import arrow.core.raise.either
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.SpeciesEstimate
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import org.plantaludum.base.observation.domain.SpeciesCoverage
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.common.types.ValidationErrors
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.support.JdbcTransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID
import java.time.LocalDate

class EnrichmentStoreIntegrationTest {
    companion object {
        private val postgres = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)

        init {
            dataSource.connection.use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database)
                    .use { it.update(Contexts()) }
            }
        }
    }

    private val jdbc = JdbcTemplate(dataSource)
    private val client = JdbcClient.create(dataSource)
    private val manager = JdbcTransactionManager(dataSource)
    private val receiver = EnrichmentStoreAdapter(client, manager)

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE quiz_enrichment_receipt, species_enrichment, gbif_batch, gbif_batch_species")
        jdbc.execute("TRUNCATE observation_media, quiz_enrichment_media_denial, observation")
    }

    @Test
    fun `counted images span datasets and deduplicate exact and species matches by occurrence and URL`() = runBlocking {
        jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES ('source-one'), ('source-two') ON CONFLICT DO NOTHING")
        jdbc.update(
            """
            INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id)
            SELECT case WHEN n = 2 THEN 'SSP' ELSE 'SP' END,'SP',n,'2025-01-01',d.id
            FROM generate_series(1,4) n JOIN gbif_observation_dataset d
              ON d.dataset_key = case WHEN n = 1 THEN 'source-one' ELSE 'source-two' END
            """.trimIndent(),
        )
        jdbc.update(
            """
            INSERT INTO observation_media(observation_id,type,url,license_type)
            SELECT o.id,'STILL_IMAGE',m.url,m.license FROM observation o
              JOIN (VALUES (1,'one','UNKNOWN'),(1,'one','CC_BY'),(1,'two','CC_BY'),(1,'three','CC_BY'),
                           (2,'one','CC_BY'),(3,'four','ALL_RIGHTS_RESERVED')) m(gbif,url,license) ON m.gbif=o.gbif_id
            """.trimIndent(),
        )
        assertThat(speciesCoverage(client, listOf("SP","EMPTY")))
            .isEqualTo(mapOf("SP" to SpeciesCoverage(2, 4), "EMPTY" to SpeciesCoverage(0, 0)))

        assertThat(receiver.accept("quiz-pair", listOf("SP", "EMPTY"), observationThreshold = 2).isRight()).isTrue()
        assertThat(jdbc.queryForList(
            "SELECT species_id FROM species_enrichment WHERE batch_waiting_since IS NOT NULL ORDER BY species_id",
            String::class.java,
        )).isEqualTo(listOf("EMPTY"))
        assertThat(jdbc.queryForList("SELECT species_id FROM species_enrichment WHERE fast_state = 'READY' ORDER BY species_id", String::class.java))
            .isEqualTo(listOf("EMPTY", "SP"))
    }

    @Test
    fun `an indivisible oversize species is isolated and does not delay a partition of the remaining keys`() = runBlocking {
        val keys = listOf("BIG", "ONE", "TWO")
        assertThat(receiver.accept("quiz-partition", keys, observationThreshold = 100).isRight()).isTrue()
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = clock_timestamp() - interval '61 seconds'")
        val store = QuizBatchStoreAdapter(client, manager, 100, 1_000, 10)
        val estimates = mapOf("BIG" to SpeciesEstimate.Count(11), "ONE" to SpeciesEstimate.Count(7), "TWO" to SpeciesEstimate.Count(6))
        val first = requireNotNull(store.freeze(estimates) { "a".repeat(64) })
        assertThat(first.species).isEqualTo(listOf("ONE"))
        assertThat(jdbc.queryForObject("SELECT batch_outcome FROM species_enrichment WHERE species_id='BIG'", String::class.java))
            .isEqualTo("OVERSIZE")
        assertThat(jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id='BIG'", String::class.java))
            .isEqualTo("READY")
        store.fail(first, EnrichmentReason.SUBMISSION_REFUSED)
        val second = requireNotNull(store.freeze(estimates) { "a".repeat(64) })
        assertThat(second.species).isEqualTo(listOf("TWO"))
    }

    @Test
    fun `known-key archive failure keeps the member reserved after another quiz and natural guard expiry`() = runBlocking {
        val id = UUID.randomUUID()
        val store = QuizBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        jdbc.update("INSERT INTO gbif_batch(id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state,download_key) VALUES (?,ARRAY['SP'],repeat('a',64),100,1000,'quiz-download','READY_TO_SAVE','held-fixture')", id)
        jdbc.update("INSERT INTO species_enrichment(species_id,batch_id) VALUES ('SP',?)", id)
        jdbc.update("INSERT INTO gbif_batch_species(batch_id,species_id,initial_observations) VALUES (?,'SP',0)", id)
        val lease = requireNotNull(store.claimImport())
        store.holdArchive(lease, EnrichmentReason.IMPORT_FAILURE, EnrichmentOutcome.FAILED)
        jdbc.update("UPDATE species_enrichment SET batch_eligible_at = clock_timestamp() - interval '1 day' WHERE species_id='SP'")
        assertThat(receiver.accept("quiz-later", listOf("SP"), observationThreshold = 100).isRight()).isTrue()
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch WHERE id = ?", String::class.java, id))
            .isEqualTo("ARCHIVE_HELD")
        assertThat(jdbc.queryForObject("SELECT batch_id FROM species_enrichment WHERE species_id='SP'", UUID::class.java))
            .isEqualTo(id)
        assertThat(store.waiting()).isEqualTo(emptyList())
    }

    @Test
    fun `a fast response cannot publish a denial committed by another writer while it waits for the occurrence`() = runBlocking {
        assertThat(receiver.accept("quiz-denied", listOf("SP"), observationThreshold = 100).isRight()).isTrue()
        val fastStore = QuizMediaFillStoreAdapter(client, manager)
        val lease = requireNotNull(fastStore.claim())
        val url = "https://example.test/denied.jpg"
        val incoming = either<ValidationErrors, CachedObservation> {
            CachedObservation.of(
                id = 0, taxonId = "SP", speciesTaxonId = "SP",
                gbifRef = GbifReference.of(44, "50c9509d-22c7-4a22-a47d-8c48425ef4a7"),
                eventDate = LocalDate.of(2025, 1, 1), location = Location(),
                media = listOf(MediaItem.of(0, "SP", MediaType.STILL_IMAGE, url, License(LicenseType.CC_BY))),
            )
        }.getOrNull()!!
        dataSource.connection.use { writer ->
            writer.autoCommit = false
            writer.createStatement().use { it.execute("SELECT pg_advisory_xact_lock(-1 - (44 % 256))") }
            writer.prepareStatement("INSERT INTO quiz_enrichment_media_denial(gbif_id,url) VALUES (44,?)").use {
                it.setString(1, url)
                it.executeUpdate()
            }
            val applying = async { fastStore.apply(lease, RawOccurrencePage(listOf(incoming), 1, true)) }
            try {
                withTimeout(3_000) {
                    while (jdbc.queryForObject(
                        "SELECT EXISTS(SELECT FROM pg_locks WHERE locktype = 'advisory' AND NOT granted)", Boolean::class.java,
                    ) != true) delay(10)
                }
            } finally {
                writer.commit()
            }
            applying.await()
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM observation WHERE gbif_id = 44", Long::class.java)).isEqualTo(0L)
        assertThat(jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id = 'SP'", String::class.java))
            .isEqualTo("EXHAUSTED")
    }
}
