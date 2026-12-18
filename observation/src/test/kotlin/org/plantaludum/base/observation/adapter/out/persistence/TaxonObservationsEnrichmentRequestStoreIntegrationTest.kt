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
import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchState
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

class TaxonObservationsEnrichmentRequestStoreIntegrationTest {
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
    private val receiver = TaxonObservationsEnrichmentRequestStoreAdapter(client, manager)

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE taxon_observations_enrichment_request, species_enrichment, gbif_batch, gbif_batch_species CASCADE")
        jdbc.execute("TRUNCATE observation_media, observation_media_permanent_denial, observation")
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
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 10)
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
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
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
        val fastStore = TaxonObservationsEnrichmentFastFillStoreAdapter(client, manager)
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
            writer.prepareStatement("INSERT INTO observation_media_permanent_denial(gbif_id,url) VALUES (44,?)").use {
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

    private var seeded = 7_000_000L
    private var quizCounter = 0

    private fun seed(species: String, observations: Int, mediaPerObservation: Int = 1) {
        repeat(observations) { index ->
            val gbifId = ++seeded
            jdbc.update("INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date) VALUES (?,?,?,'2025-01-01')", species, species, gbifId)
            repeat(mediaPerObservation) { n ->
                jdbc.update(
                    "INSERT INTO observation_media(observation_id,type,url,license_type) SELECT id,'STILL_IMAGE',?,'CC_BY' FROM observation WHERE gbif_id = ?",
                    "https://example.test/$species/$index-$n.jpg", gbifId,
                )
            }
        }
    }

    private suspend fun accept(species: String, threshold: Int) =
        assertThat(receiver.accept("quiz-${++quizCounter}", listOf(species), observationThreshold = threshold).isRight()).isTrue()

    private fun lanes(species: String): Pair<String?, Boolean> = jdbc.queryForObject(
        "SELECT fast_state, batch_waiting_since IS NOT NULL FROM species_enrichment WHERE species_id = ?",
        { row, _ -> row.getString(1) to row.getBoolean(2) }, species,
    )!!

    @Test
    fun `observations and media decide the two lanes independently at the configured thresholds`() = runBlocking {
        seed("O12", 12); accept("O12", 100)
        assertThat(lanes("O12")).isEqualTo("READY" to true)
        seed("T10", 12); accept("T10", 10)
        assertThat(lanes("T10")).isEqualTo("READY" to false)
        seed("M20", 10, mediaPerObservation = 2); accept("M20", 100)
        assertThat(lanes("M20")).isEqualTo(null to true)
        seed("M30", 30); accept("M30", 100)
        assertThat(lanes("M30")).isEqualTo(null to true)
        seed("BIG", 25, mediaPerObservation = 2); accept("BIG", 101)
        assertThat(lanes("BIG")).isEqualTo(null to true)
        listOf(0 to true, 99 to true, 100 to false, 101 to false).forEach { (count, batch) ->
            val key = "N$count"
            seed(key, count); accept(key, 100)
            assertThat(lanes(key).second).isEqualTo(batch)
        }
        seed("N100", 0); accept("N100", 101)
        assertThat(lanes("N100").second).isEqualTo(true)
    }

    @Test
    fun `a duplicate reception and two concurrent receptions of one quiz write a single receipt`() = runBlocking {
        val twice = listOf(async { receiver.accept("same", listOf("DUP"), 100) }, async { receiver.accept("same", listOf("DUP"), 100) })
        twice.forEach { assertThat(it.await().isRight()).isTrue() }
        assertThat(receiver.accept("same", listOf("DUP"), 100).isRight()).isTrue()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_observations_enrichment_request WHERE source_id = 'same'", Long::class.java)).isEqualTo(1L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM species_enrichment WHERE species_id = 'DUP'", Long::class.java)).isEqualTo(1L)
    }

    @Test
    fun `species arriving in the window join one batch, a later arrival waits for the next, and the window is not extended`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q1", listOf("A", "B"), 100)
        assertThat(store.waiting()).isEqualTo(emptyList())
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        receiver.accept("q2", listOf("B", "C"), 100)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM species_enrichment WHERE batch_waiting_since > clock_timestamp() - interval '5 seconds'", Long::class.java))
            .isEqualTo(1L)
        assertThat(store.waiting()).isEqualTo(listOf("A", "B", "C"))
        val estimates = mapOf("A" to SpeciesEstimate.Count(1), "B" to SpeciesEstimate.Count(1), "C" to SpeciesEstimate.Count(1))
        val first = requireNotNull(store.freeze(estimates) { "a".repeat(64) })
        assertThat(first.species).isEqualTo(listOf("A", "B", "C"))
        receiver.accept("q3", listOf("B", "D"), 100)
        assertThat(jdbc.queryForList("SELECT species_id FROM species_enrichment WHERE batch_waiting_since IS NOT NULL", String::class.java))
            .isEqualTo(listOf("D"))
        assertThat(store.waiting()).isEqualTo(emptyList())
        jdbc.update("UPDATE gbif_batch SET state = 'POLLING', download_key = 'k', lease_token = NULL, lease_until = NULL")
        jdbc.update("UPDATE gbif_batch SET state = 'DONE'")
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds' WHERE species_id = 'D'")
        assertThat(requireNotNull(store.freeze(mapOf("D" to SpeciesEstimate.Count(1))) { "b".repeat(64) }).species).isEqualTo(listOf("D"))
    }

    @Test
    fun `a species that reaches the threshold before the freeze is dropped and no empty batch is created`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-gone", listOf("LATE"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        seed("LATE", 100)
        assertThat(store.freeze(emptyMap()) { "a".repeat(64) }).isEqualTo(null)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM gbif_batch", Long::class.java)).isEqualTo(0L)
        assertThat(jdbc.queryForObject("SELECT batch_waiting_since IS NULL FROM species_enrichment WHERE species_id='LATE'", Boolean::class.java)).isEqualTo(true)
    }

    @Test
    fun `one account runs one request and guards follow the outcome, 1 hour for a certain failure`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-a", listOf("ONE"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        val lease = requireNotNull(store.freeze(mapOf("ONE" to SpeciesEstimate.Count(1))) { "a".repeat(64) })
        receiver.accept("q-a2", listOf("TWO"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds' WHERE species_id = 'TWO'")
        assertThat(store.waiting()).isEqualTo(emptyList())
        store.fail(lease, EnrichmentReason.SUBMISSION_REFUSED)
        val hours = jdbc.queryForObject(
            "SELECT round(extract(epoch FROM batch_eligible_at - batch_finished_at) / 3600) FROM species_enrichment WHERE species_id = 'ONE'",
            Long::class.java,
        )
        assertThat(hours).isEqualTo(1L)
        receiver.accept("q-b", listOf("ONE"), 100)
        assertThat(jdbc.queryForObject("SELECT batch_waiting_since IS NULL FROM species_enrichment WHERE species_id = 'ONE'", Boolean::class.java)).isEqualTo(true)
        jdbc.update("UPDATE species_enrichment SET batch_eligible_at = clock_timestamp() - interval '1 second' WHERE species_id = 'ONE'")
        receiver.accept("q-c", listOf("ONE"), 100)
        assertThat(jdbc.queryForObject("SELECT batch_waiting_since IS NOT NULL FROM species_enrichment WHERE species_id = 'ONE'", Boolean::class.java)).isEqualTo(true)
    }

    @Test
    fun `a submission lease lost after the POST stays uncertain and keeps the members reserved`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-u", listOf("UNC"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        val lease = requireNotNull(store.freeze(mapOf("UNC" to SpeciesEstimate.Count(1))) { "a".repeat(64) })
        jdbc.update("UPDATE gbif_batch SET lease_until = clock_timestamp() - interval '1 second'")
        val recovered = requireNotNull(store.claimRemote())
        assertThat(recovered.state).isEqualTo(BatchState.UNCERTAIN)
        assertThat(recovered.key).isEqualTo(null)
        assertThat(jdbc.queryForObject("SELECT batch_id IS NOT NULL FROM species_enrichment WHERE species_id = 'UNC'", Boolean::class.java)).isEqualTo(true)
        store.defer(lease, BatchState.POLLING, java.time.Duration.ZERO)
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch", String::class.java)).isEqualTo("UNCERTAIN")
        receiver.accept("q-u2", listOf("UNC"), 100)
        assertThat(store.waiting()).isEqualTo(emptyList())
    }

    @Test
    fun `a batch resumes with its own key while polling or saving and an old token cannot write`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-r", listOf("RES"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        val lease = requireNotNull(store.freeze(mapOf("RES" to SpeciesEstimate.Count(1))) { "a".repeat(64) })
        store.attach(lease, "RES-KEY")
        jdbc.update("UPDATE gbif_batch SET next_action_at = clock_timestamp()")
        val polling = requireNotNull(store.claimRemote())
        assertThat(polling.key).isEqualTo("RES-KEY")
        jdbc.update("UPDATE gbif_batch SET lease_until = clock_timestamp() - interval '1 second'")
        val again = requireNotNull(store.claimRemote())
        assertThat(again.token == polling.token).isEqualTo(false)
        store.defer(polling, BatchState.READY_TO_SAVE, java.time.Duration.ZERO)
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch", String::class.java)).isEqualTo("POLLING")
        store.defer(again, BatchState.READY_TO_SAVE, java.time.Duration.ZERO)
        val saving = requireNotNull(store.claimImport())
        assertThat(saving.key).isEqualTo("RES-KEY")
    }

    @Test
    fun `a transition waiting on a row lock until after the lease expiry is refused`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-l", listOf("LCK"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        val lease = requireNotNull(store.freeze(mapOf("LCK" to SpeciesEstimate.Count(1))) { "a".repeat(64) })
        jdbc.update("UPDATE gbif_batch SET lease_until = clock_timestamp() + interval '1 second'")
        dataSource.connection.use { other ->
            other.autoCommit = false
            other.createStatement().use { it.execute("SELECT 1 FROM gbif_batch FOR UPDATE") }
            val attaching = async { store.attach(lease, "LATE-KEY") }
            try {
                withTimeout(5_000) {
                    while (jdbc.queryForObject("SELECT NOT (lease_until > clock_timestamp()) FROM gbif_batch", Boolean::class.java) != true) delay(20)
                }
            } finally {
                other.rollback()
            }
            attaching.await()
        }
        assertThat(jdbc.queryForObject("SELECT download_key IS NULL FROM gbif_batch", Boolean::class.java)).isEqualTo(true)
    }

    private fun photoObservation(gbifId: Long, species: String, photos: Int) = either<ValidationErrors, CachedObservation> {
        CachedObservation.of(
            0, species, GbifReference.of(gbifId, "50c9509d-22c7-4a22-a47d-8c48425ef4a7"),
            LocalDate.of(2025, 1, 1), Location(),
            (0 until photos).map { MediaItem.of(0, species, MediaType.STILL_IMAGE, "https://example.test/r/$gbifId-$it.jpg", License(LicenseType.CC_BY)) },
            speciesTaxonId = species,
        )
    }.getOrNull()!!

    private suspend fun rapidAdded(species: String, localMedia: Int, page: List<Pair<Long, Int>>): Pair<String?, Long> {
        seed(species, localMedia)
        receiver.accept("rapid-${++quizCounter}", listOf(species), 1)
        jdbc.update("UPDATE species_enrichment SET fast_last_get_at = NULL")
        val fastStore = TaxonObservationsEnrichmentFastFillStoreAdapter(client, manager)
        val lease = fastStore.claim() ?: return null to 0
        if (!fastStore.needsSearch(lease)) return jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id = ?", String::class.java, species) to 0
        fastStore.apply(lease, RawOccurrencePage(page.map { (id, photos) -> photoObservation(id, species, photos) }, page.size, false))
        return jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id = ?", String::class.java, species) to
            jdbc.queryForObject("SELECT count(*) FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.species_taxon_id = ?", Long::class.java, species)!! - localMedia
    }

    @Test
    fun `the rapid lane fills up to twenty media and never queries a species that already has them`() = runBlocking {
        assertThat(rapidAdded("R0", 0, (1L..30L).map { 8_000_000 + it to 1 })).isEqualTo("REACHED" to 20L)
        assertThat(rapidAdded("R12", 12, (1L..30L).map { 8_100_000 + it to 1 })).isEqualTo("REACHED" to 8L)
        assertThat(rapidAdded("R19", 19, listOf(8_200_001L to 3))).isEqualTo("REACHED" to 1L)
        assertThat(rapidAdded("R20", 20, emptyList())).isEqualTo(null to 0L)
        assertThat(rapidAdded("R25", 25, emptyList())).isEqualTo(null to 0L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM species_enrichment WHERE species_id IN ('R20','R25') AND fast_state IS NULL", Long::class.java))
            .isEqualTo(2L)
    }

    @Test
    fun `a species still short of twenty keeps its raw offset after a short page`() = runBlocking {
        val (state, added) = rapidAdded("POOR", 0, listOf(8_300_001L to 2))
        assertThat(state).isEqualTo("READY")
        assertThat(added).isEqualTo(2L)
        assertThat(jdbc.queryForObject("SELECT fast_offset FROM species_enrichment WHERE species_id='POOR'", Int::class.java)).isEqualTo(1)
    }

    private fun runbookBlocks(): List<String> {
        val docs = generateSequence(java.nio.file.Path.of("").toAbsolutePath()) { it.parent }
            .map { it.resolve("docs/enrichment.md") }.first(java.nio.file.Files::exists)
        val text = java.nio.file.Files.readString(docs).substringAfter("### Transitions opérateur hors API")
        return Regex("```sql\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(text).map { it.groupValues[1] }.toList()
    }

    private fun runbook(sql: String, values: Map<String, String>) {
        val script = sql.lines().filterNot { it.startsWith("\\set") }.joinToString("\n")
            .replace(Regex(":'(\\w+)'")) { "'" + values.getValue(it.groupValues[1]).replace("'", "''") + "'" }
        dataSource.connection.use { it.createStatement().execute(script) }
    }

    private fun operatorBatch(state: String, key: String?, species: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO gbif_batch(id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state,download_key,zip_sha256) VALUES (?,ARRAY[?],repeat('a',64),100,1000,'op',?,?,?)",
            id, species, state, key, key?.let { "z".repeat(64) },
        )
        jdbc.update("INSERT INTO species_enrichment(species_id,batch_id) VALUES (?,?)", species, id)
        jdbc.update("INSERT INTO gbif_batch_species(batch_id,species_id,initial_observations) VALUES (?,?,0)", id, species)
        return id
    }

    @Test
    fun `the operator runbook resumes a held archive with the same key and keeps the cursor and fingerprint`() {
        val resume = runbookBlocks()[0]
        val batch = operatorBatch("ARCHIVE_HELD", "HELD-KEY", "HLD")
        jdbc.update("UPDATE gbif_batch_species SET last_gbif_id = 77, outcome = 'FAILED', reason = 'IMPORT_FAILURE', finished_at = now() WHERE batch_id = ?", batch)
        val values = mapOf("batch_id" to batch.toString(), "download_key" to "HELD-KEY", "operator_actor" to "ops@example.test", "operator_proof" to "volume repaired")
        runbook(resume, values + ("download_key" to "OTHER-KEY"))
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch WHERE id = ?", String::class.java, batch)).isEqualTo("ARCHIVE_HELD")
        runbook(resume, values)
        assertThat(jdbc.queryForObject("SELECT state || ':' || download_key || ':' || operator_decision || ':' || operator_actor FROM gbif_batch WHERE id = ?", String::class.java, batch))
            .isEqualTo("READY_TO_SAVE:HELD-KEY:RESUME_KNOWN_KEY:ops@example.test")
        assertThat(jdbc.queryForObject("SELECT last_gbif_id || ':' || coalesce(outcome,'open') FROM gbif_batch_species WHERE batch_id = ?", String::class.java, batch))
            .isEqualTo("77:open")
        assertThat(jdbc.queryForObject("SELECT zip_sha256 FROM gbif_batch WHERE id = ?", String::class.java, batch)).isEqualTo("z".repeat(64))
    }

    @Test
    fun `the operator runbook re-arms an uncertain submission only with an actor, a proof and a neutralisation record`() {
        val (prelude, rearm) = runbookBlocks().let { blocks ->
            blocks[0].substringBefore("WITH resumed") to blocks[1]
        }
        val batch = operatorBatch("UNCERTAIN", null, "UNK")
        val values = mapOf("batch_id" to batch.toString(), "operator_actor" to "ops@example.test", "operator_proof" to "GBIF support ticket 1",
            "neutralization_record" to "")
        runbook(prelude + rearm + "\nCOMMIT;", values)
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch WHERE id = ?", String::class.java, batch)).isEqualTo("UNCERTAIN")
        runbook(prelude + rearm + "\nCOMMIT;", values + ("neutralization_record" to "old replicas stopped, credentials rotated"))
        assertThat(jdbc.queryForObject("SELECT state || ':' || error || ':' || operator_decision FROM gbif_batch WHERE id = ?", String::class.java, batch))
            .isEqualTo("FAILED:OPERATOR_PROVEN_ABSENT:REARM_PROVEN_ABSENT")
        assertThat(jdbc.queryForObject("SELECT batch_id IS NULL AND batch_waiting_since IS NOT NULL FROM species_enrichment WHERE species_id = 'UNK'", Boolean::class.java)).isEqualTo(true)
        assertThat(jdbc.queryForObject("SELECT outcome FROM gbif_batch_species WHERE batch_id = ?", String::class.java, batch)).isEqualTo("FAILED")
    }

    @Test
    fun `the rapid lane waits 350 ms between two requests of the whole deployment`() = runBlocking {
        seed("PACE", 0); receiver.accept("pace-q", listOf("PACE"), 1)
        jdbc.update("UPDATE species_enrichment SET fast_last_get_at = NULL")
        val fastStore = TaxonObservationsEnrichmentFastFillStoreAdapter(client, manager)
        val lease = requireNotNull(fastStore.claim())
        assertThat(fastStore.needsSearch(lease)).isTrue()
        fastStore.apply(lease, RawOccurrencePage(emptyList(), 100, false))
        assertThat(fastStore.claim()).isEqualTo(null)
        delay(450)
        assertThat(fastStore.claim() != null).isTrue()
    }

    @Test
    fun `attach reports why a verified key was not stored`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000, "slot")
        fun leased(species: String, state: String, key: String? = null): org.plantaludum.base.observation.application.port.out.BatchLease {
            val id = operatorBatch(state, key, species)
            val token = UUID.randomUUID()
            jdbc.update("UPDATE gbif_batch SET account_slot = 'slot', lease_token = ?, lease_until = clock_timestamp() + interval '60 seconds' WHERE id = ?", token, id)
            return org.plantaludum.base.observation.application.port.out.BatchLease(
                id, token, BatchState.valueOf(state), listOf(species), java.time.Instant.now(), java.time.Instant.now(),
                "a".repeat(64), 1_000, null, null, 0, null, null, null, null,
            )
        }
        val uncertain = leased("U1", "UNCERTAIN")
        val active = operatorBatch("POLLING", "ACTIVE-KEY", "U2")
        jdbc.update("UPDATE gbif_batch SET account_slot = 'slot' WHERE id = ?", active)
        assertThat(store.attach(uncertain, "FOUND-KEY")).isEqualTo(AttachResult.ACCOUNT_BUSY)
        assertThat(store.attach(uncertain, "ACTIVE-KEY")).isEqualTo(AttachResult.KEY_IN_USE)
        assertThat(jdbc.queryForObject("SELECT download_key IS NULL FROM gbif_batch WHERE id = ?", Boolean::class.java, uncertain.id)).isEqualTo(true)
        jdbc.update("UPDATE gbif_batch SET state = 'DONE' WHERE id = ?", active)
        assertThat(store.attach(uncertain, "FOUND-KEY")).isEqualTo(AttachResult.ATTACHED)
        assertThat(store.attach(uncertain, "FOUND-KEY")).isEqualTo(AttachResult.LEASE_LOST)
    }

    @Test
    fun `the operator runbook resumes a suspended poll with the same key`() {
        val resume = runbookBlocks()[0]
        val batch = operatorBatch("SUSPENDED", "SUS-KEY", "SUS")
        val values = mapOf("batch_id" to batch.toString(), "download_key" to "SUS-KEY", "operator_actor" to "ops@example.test", "operator_proof" to "GBIF reachable again")
        runbook(resume, values)
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch WHERE id = ?", String::class.java, batch)).isEqualTo("SUSPENDED")
        jdbc.update("UPDATE gbif_batch SET error = 'POLL_REFUSED_FINAL' WHERE id = ?", batch)
        runbook(resume, values)
        assertThat(jdbc.queryForObject("SELECT state || ':' || download_key FROM gbif_batch WHERE id = ?", String::class.java, batch))
            .isEqualTo("POLLING:SUS-KEY")
    }

    @Test
    fun `a species arriving during the estimate waits for the next batch and does not postpone this one`() = runBlocking {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000)
        receiver.accept("q-early", listOf("EARLY"), 100)
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds'")
        receiver.accept("q-arrival", listOf("ARRIVAL"), 100)
        val lease = store.freeze(mapOf("EARLY" to SpeciesEstimate.Count(1))) { "a".repeat(64) }
        assertThat(lease?.species).isEqualTo(listOf("EARLY"))
        assertThat(jdbc.queryForObject("SELECT batch_waiting_since IS NOT NULL FROM species_enrichment WHERE species_id = 'ARRIVAL'", Boolean::class.java)).isEqualTo(true)
    }

    @Test
    fun `a rate limited rapid search ends the attempt and holds the whole lane for its Retry-After`() = runBlocking {
        seed("SLOW", 0); receiver.accept("slow-q", listOf("SLOW"), 1)
        jdbc.update("UPDATE species_enrichment SET fast_last_get_at = NULL")
        val fastStore = TaxonObservationsEnrichmentFastFillStoreAdapter(client, manager)
        fastStore.fail(requireNotNull(fastStore.claim()), java.time.Duration.ofSeconds(90))
        assertThat(jdbc.queryForObject(
            "SELECT fast_state || ':' || (fast_pace_until > clock_timestamp() + interval '60 seconds') FROM species_enrichment WHERE species_id = 'SLOW'",
            String::class.java,
        )).isEqualTo("FAILED:true")
    }

  @Test
  fun `the rapid lane stops counting a cached photo whose source now says ND`() = runBlocking {
    val species = "ND-CHECK"
    val gbifId = 8_405_001L
    val original = photoObservation(gbifId, species, 1)
    assertThat(rapidAdded(species, 0, listOf(gbifId to 1)).second).isEqualTo(1L)
    jdbc.update("UPDATE species_enrichment SET fast_last_get_at = NULL")
    val store = TaxonObservationsEnrichmentFastFillStoreAdapter(client, manager)
    val lease = requireNotNull(store.claim())
    val nd = requireNotNull(LicenseType.parse("CC BY-ND 4.0"))
    val corrected = original.withMedia(original.media.map { it.withLicense(License(nd)) })
    store.apply(lease, RawOccurrencePage(listOf(corrected), 1, true))
    assertThat(speciesCoverage(client, listOf(species)).getValue(species)).isEqualTo(SpeciesCoverage(0, 0))
    assertThat(jdbc.queryForObject("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = ?", Long::class.java, gbifId))
      .isEqualTo(0L)
  }

  @Test
  fun `the rapid lane does not consume a dataset identifier for a dataset it already knows`() = runBlocking {
    fun consumed() = jdbc.queryForObject(
      "SELECT pg_sequence_last_value(pg_get_serial_sequence('gbif_observation_dataset','id')::regclass)", Long::class.java,
    )
    rapidAdded("SEQ0", 0, listOf(8_400_001L to 1))
    jdbc.update("UPDATE species_enrichment SET fast_state = 'EXHAUSTED', fast_next_action_at = NULL")
    val before = consumed()
    assertThat(rapidAdded("SEQ1", 0, (1L..10L).map { 8_400_100 + it to 1 }).second).isEqualTo(10L)
    assertThat(consumed()).isEqualTo(before)
  }

  @Test
  fun `a suspended batch is claimed only when its probe is due and keeps the account busy until then`() = runBlocking {
    val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000, "op")
    val batch = operatorBatch("SUSPENDED", "KEY-S", "SUS")
    jdbc.update("UPDATE gbif_batch SET attempts = 6, error = 'POLL_UNAVAILABLE', next_action_at = clock_timestamp() + interval '30 minutes' WHERE id = ?", batch)
    assertThat(store.claimRemote()).isEqualTo(null)
    receiver.accept("q-blocked", listOf("NEXT"), 100)
    jdbc.update("UPDATE species_enrichment SET batch_waiting_since = now() - interval '61 seconds' WHERE species_id = 'NEXT'")
    assertThat(store.waiting()).isEqualTo(emptyList())
    jdbc.update("UPDATE gbif_batch SET next_action_at = clock_timestamp() WHERE id = ?", batch)
    val restarted = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000, "op")
    val lease = requireNotNull(restarted.claimRemote())
    assertThat(lease.state).isEqualTo(BatchState.SUSPENDED)
    assertThat(lease.attempts).isEqualTo(6)
    assertThat(lease.lastError).isEqualTo("POLL_UNAVAILABLE")
    restarted.defer(lease, BatchState.POLLING, java.time.Duration.ZERO, attempts = 0)
    assertThat(requireNotNull(restarted.claimRemote()).state).isEqualTo(BatchState.POLLING)
  }

  @Test
  fun `a definitively refused batch is left to the operator and an uncertain one keeps no key`() = runBlocking {
    val store = TaxonObservationsEnrichmentBatchStoreAdapter(client, manager, 100, 1_000, 3_000_000, "op")
    val refused = operatorBatch("SUSPENDED", "KEY-R", "REF")
    jdbc.update("UPDATE gbif_batch SET error = 'POLL_REFUSED_FINAL' WHERE id = ?", refused)
    assertThat(store.claimRemote()).isEqualTo(null)
    val uncertain = operatorBatch("UNCERTAIN", null, "UNC2")
    val lease = requireNotNull(store.claimRemote())
    assertThat(lease.id).isEqualTo(uncertain)
    assertThat(lease.state).isEqualTo(BatchState.UNCERTAIN)
    assertThat(lease.key).isEqualTo(null)
  }
}
