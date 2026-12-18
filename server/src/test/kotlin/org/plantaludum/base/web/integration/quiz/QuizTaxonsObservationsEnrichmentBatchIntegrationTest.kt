package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.annotation.DirtiesContext
import java.net.InetSocketAddress
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Order(Int.MAX_VALUE)
class QuizTaxonsObservationsEnrichmentBatchIntegrationTest : BaseWebTest() {
    companion object {
        init {
            // Earlier classes leave intents and species states behind; the workers of this class's context would deliver them.
            java.sql.DriverManager.getConnection(BaseWebTest.postgres.jdbcUrl, BaseWebTest.postgres.username, BaseWebTest.postgres.password).use { connection ->
                connection.createStatement().use { statement ->
                    val ready = statement.executeQuery("SELECT to_regclass('gbif_batch_species') IS NOT NULL").use { it.next() && it.getBoolean(1) }
                    if (ready) {
                        statement.execute("TRUNCATE quiz_taxons_observations_enrichment_outbox, taxon_observations_enrichment_request, species_enrichment, gbif_batch, gbif_batch_species CASCADE")
                    }
                }
            }
        }
        private val archiveDirectory = Files.createTempDirectory("quiz-dwca-test")
        private val requests = LinkedBlockingQueue<String>()
        private val historyReads = AtomicInteger()
        private val fastOffsets = LinkedBlockingQueue<String>()
        private val downloadBlocked = CountDownLatch(1)
        private val releaseDownload = CountDownLatch(1)
        private val searchBlocked = CountDownLatch(1)
        private val releaseSearch = CountDownLatch(1)
        private val batchSearches = AtomicInteger()
        private val transportWorkers = Executors.newVirtualThreadPerTaskExecutor()
        private val archive = ByteArrayOutputStream().let { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("occurrence.txt"))
                zip.write(
                    """
                    gbifID	taxonKey	datasetKey	eventDate	occurrenceStatus	license	recordedBy	basisOfRecord
                    48566001	BATCH4	50c9509d-22c7-4a22-a47d-8c48425ef4a7	2025-01-01	PRESENT	CC_BY_4_0	Fixture author	HUMAN_OBSERVATION
                    48566001	BATCH4	50c9509d-22c7-4a22-a47d-8c48425ef4a7	2025-01-01	PRESENT	CC_BY_4_0	Fixture author	HUMAN_OBSERVATION
                    48566002	BATCH5	50c9509d-22c7-4a22-a47d-8c48425ef4a7	not-a-date	PRESENT	CC_BY_4_0	Fixture author	HUMAN_OBSERVATION
                    """.trimIndent().toByteArray(),
                )
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("multimedia.txt"))
                zip.write(
                    """
                    gbifID	type	identifier	license	rightsHolder	creator
                    48566001	StillImage	https://example.test/a.jpg	CC_BY_4_0	Rights holder	Alternate creator
                    48566001	StillImage	https://example.test/a.jpg	CC_BY_4_0	Rights holder	Alternate creator
                    48566001	StillImage	https://example.test/b.jpg	ALL_RIGHTS_RESERVED	Rights holder	Alternate creator
                    48566002	StillImage	https://example.test/c.jpg	CC_BY_4_0	Rights holder	Alternate creator
                    """.trimIndent().toByteArray(),
                )
                zip.closeEntry()
            }
            bytes.toByteArray()
        }
        private val fakeGbif = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = transportWorkers
            createContext("/v1/occurrence/search") { exchange ->
                val query = exchange.requestURI.rawQuery
                val fast = "taxonKey=FAST1" in query && "limit=0" !in query
                val stale = "taxonKey=BATCH4" in query && "limit=0" !in query && batchSearches.getAndIncrement() == 0
                if (stale) {
                    searchBlocked.countDown()
                    releaseSearch.await(20, TimeUnit.SECONDS)
                }
                if (fast) fastOffsets.add(query)
                val response = when {
                    stale -> """
                        {"offset":0,"limit":100,"endOfRecords":true,"count":1,"results":[{
                          "key":48566001,"datasetKey":"50c9509d-22c7-4a22-a47d-8c48425ef4a7",
                          "occurrenceStatus":"PRESENT","basisOfRecord":"HUMAN_OBSERVATION","eventDate":"2025-01-01",
                          "media":[{"type":"StillImage","identifier":"https://example.test/stale.jpg","license":"CC BY 4.0"}]
                        }]}
                    """.trimIndent()
                    fast && "offset=0" in query -> """{"offset":0,"limit":100,"endOfRecords":false,"count":2,"results":[{"key":48566100,"occurrenceStatus":"ABSENT"}]}"""
                    fast -> """
                        {"offset":1,"limit":100,"endOfRecords":true,"count":2,"results":[{
                          "key":48566101,"datasetKey":"50c9509d-22c7-4a22-a47d-8c48425ef4a7",
                          "occurrenceStatus":"PRESENT","basisOfRecord":"HUMAN_OBSERVATION","eventDate":"2025-01-01",
                          "media":[
                            {"type":"StillImage","identifier":"https://example.test/first.jpg","license":"CC BY 4.0","rightsHolder":"Fast fixture"},
                            {"type":"StillImage","identifier":"https://example.test/second.jpg","license":"CC BY 4.0"},
                            {"type":"StillImage","identifier":"https://example.test/third.jpg","license":"CC BY 4.0"}
                          ]
                        }]}
                    """.trimIndent()
                    else -> """{"offset":0,"limit":0,"endOfRecords":true,"count":0,"results":[]}"""
                }.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            createContext("/v1/occurrence/download/request") { exchange ->
                val request = exchange.requestBody.bufferedReader().use { it.readText() }
                requests.add(request)
                if (request.contains("FAST1")) {
                    downloadBlocked.countDown()
                    releaseDownload.await(20, TimeUnit.SECONDS)
                }
                if (request.contains("BATCH4")) {
                    val response = "fixture-archive".toByteArray()
                    exchange.sendResponseHeaders(201, response.size.toLong())
                    exchange.responseBody.use { it.write(response) }
                } else {
                    exchange.responseHeaders.add("Retry-After", "0")
                    exchange.sendResponseHeaders(503, -1)
                    exchange.close()
                }
            }
            createContext("/v1/occurrence/download/fixture-archive") { exchange ->
                val response = """{"key":"fixture-archive","status":"SUCCEEDED","size":${archive.size},"totalRecords":3,"downloadLink":"http://127.0.0.1:${address.port}/fixture.zip","doi":"10.15468/fixture"}""".toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            createContext("/fixture.zip") { exchange ->
                exchange.sendResponseHeaders(200, archive.size.toLong())
                exchange.responseBody.use { it.write(archive) }
            }
            createContext("/v2/taxon/") { exchange ->
                if (exchange.requestURI.path.endsWith("/BATCH7")) {
                    val response = """{"key":"BATCH7"}""".toByteArray()
                    exchange.sendResponseHeaders(200, response.size.toLong())
                    exchange.responseBody.use { it.write(response) }
                } else {
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                }
            }
            createContext("/v1/occurrence/download/user/fixture") { exchange ->
                historyReads.incrementAndGet()
                val response = """{"offset":0,"limit":100,"endOfRecords":true,"results":[]}""".toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun configure(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${fakeGbif.address.port}" }
            registry.add("observation.ingest.gbif.username") { "fixture" }
            registry.add("observation.ingest.gbif.password") { "fixture" }
            registry.add("observation.taxon-observations-enrichment.enabled") { "true" }
            registry.add("observation.gbif.request-timeout-millis") { "60000" }
            registry.add("observation.gbif.socket-timeout-millis") { "60000" }
            registry.add("observation.taxon-observations-enrichment.archive-directory") { archiveDirectory.toString() }
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate

    @AfterAll
    fun closeTransport() {
        releaseSearch.countDown()
        releaseDownload.countDown()
        fakeGbif.stop(0)
        transportWorkers.shutdownNow()
        archiveDirectory.toFile().deleteRecursively()
    }

    @Test
    @Order(1)
    fun `multiple creations group across quizzes and empty history cannot authorize resubmission`() {
        val keys = listOf("BATCH1", "BATCH2", "BATCH3")
        for (key in keys) {
            jdbc.update(
                "INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, rank, status) VALUES (?, ?, ?, 'species', 'accepted')",
                key, "Test $key", "Test $key",
            )
        }
        val api = ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class)
        runBlocking {
            assertThat(api.accept(TaxonObservationsEnrichmentCommand("batch-fixture-1", keys.take(2))).isRight()).isTrue()
            assertThat(api.accept(TaxonObservationsEnrichmentCommand("batch-fixture-2", keys.drop(1))).isRight()).isTrue()
        }
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = clock_timestamp() - interval '61 seconds' WHERE species_id IN (?, ?, ?)", *keys.toTypedArray())
        val request = requests.poll(12, TimeUnit.SECONDS).orEmpty()
        assertThat(request.contains(""""values":["BATCH1","BATCH2","BATCH3"]""")).isTrue()
        assertThat(await { historyReads.get() > 0 }).isTrue()
        assertThat(jdbc.queryForObject("SELECT state FROM gbif_batch WHERE 'BATCH1' = ANY(species_ids)", String::class.java))
            .isEqualTo("UNCERTAIN")

        runBlocking {
            assertThat(api.accept(TaxonObservationsEnrichmentCommand("batch-fixture-retry", keys)).isRight()).isTrue()
        }
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM gbif_batch_species WHERE species_id IN (?, ?, ?) AND finished_at IS NULL",
            Long::class.java,
            *keys.toTypedArray(),
        )).isEqualTo(3L)
        assertThat(requests.poll(2, TimeUnit.SECONDS)).isEqualTo(null)
    }

    @Test
    @Order(2)
    fun `archive import counts distinct source and usable occurrences for each member`() {
        val keys = listOf("BATCH4", "BATCH5", "BATCH6", "BATCH7")
        for (key in keys) {
            jdbc.update(
                "INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, rank, status) VALUES (?, ?, ?, 'species', 'accepted')",
                key, "Test $key", "Test $key",
            )
        }
        runBlocking {
            val api = ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class)
            assertThat(api.accept(TaxonObservationsEnrichmentCommand("batch-fixture-archive", keys)).isRight()).isTrue()
        }
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = clock_timestamp() - interval '61 seconds' WHERE species_id IN (?, ?, ?, ?)", *keys.toTypedArray())
        assertThat(requests.poll(12, TimeUnit.SECONDS).orEmpty().contains(""""values":["BATCH4","BATCH5","BATCH6","BATCH7"]""")).isTrue()
        try {
            assertThat(searchBlocked.await(8, TimeUnit.SECONDS)).isTrue()
            assertThat(await(16_000) {
                jdbc.queryForList("SELECT state FROM gbif_batch WHERE download_key = 'fixture-archive'", String::class.java)
                    .singleOrNull() == "DONE"
            }).isTrue()
        } finally {
            releaseSearch.countDown()
        }
        assertThat(await {
            jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id='BATCH4'", String::class.java) == "EXHAUSTED"
        }).isTrue()
        val counts = jdbc.queryForList(
            """
            SELECT species_id || ':' || outcome || ':' || source_count || ':' || importable_count || ':' || added_count || ':' || deficit
            FROM gbif_batch_species WHERE species_id IN (?, ?, ?, ?) ORDER BY species_id
            """.trimIndent(),
            String::class.java, *keys.toTypedArray(),
        )
        assertThat(counts).isEqualTo(listOf(
            "BATCH4:PARTIAL:1:1:1:999", "BATCH5:EMPTY:1:0:0:1000", "BATCH6:FAILED:0:0:0:1000", "BATCH7:EMPTY:0:0:0:1000",
        ))
        assertThat(jdbc.queryForObject(
            "SELECT round(extract(epoch FROM batch_eligible_at - batch_finished_at) / 86400) FROM species_enrichment WHERE species_id = 'BATCH4'",
            Long::class.java,
        )).isEqualTo(30L)
        assertThat(jdbc.queryForList(
            """
            SELECT o.recorded_by || ':' || m.license_rights_holder || ':' || m.url
            FROM observation o JOIN observation_media m ON o.id = m.observation_id WHERE o.gbif_id IN (48566001, 48566002)
            """.trimIndent(),
            String::class.java,
        )).isEqualTo(listOf("Fixture author:Rights holder:https://example.test/a.jpg"))
        val reader = ModuleApiRegistry.require(ObservationApi::class)
        runBlocking {
            val cached = reader.getCachedImagesForTaxa(GetCachedImagesForTaxaQuery(listOf("BATCH4", "BATCH5")))
                .getOrNull()!!.byTaxon
            assertThat(cached.mapValues { entry -> entry.value.map { it.url } })
                .isEqualTo(mapOf("BATCH4" to listOf("https://example.test/a.jpg")))
            val played = reader.getObservationsForTaxa(GetObservationsForTaxaQuery(listOf("BATCH4")))
                .getOrNull()!!.byTaxon.getValue("BATCH4").observations
            assertThat(played.map { it.image.url }).isEqualTo(listOf("https://example.test/a.jpg"))
        }
    }

    @Test
    @Order(3)
    fun `rapid fill advances the raw cursor and keeps only one new image at nineteen`() {
        jdbc.update(
            "INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, rank, status) VALUES ('FAST1', 'Rapid fixture', 'Rapid fixture', 'species', 'accepted')",
        )
        jdbc.update("INSERT INTO observation(taxon_id, species_taxon_id, gbif_id, event_date) VALUES ('FAST1','FAST1',48566099,'2025-01-01')")
        jdbc.update(
            """
            INSERT INTO observation_media(observation_id, type, url, license_type)
            SELECT o.id, 'STILL_IMAGE', 'https://example.test/fixture-' || n || '.jpg', 'UNKNOWN'
            FROM observation o CROSS JOIN generate_series(1,19) n WHERE o.gbif_id = 48566099
            """.trimIndent(),
        )
        runBlocking {
            val api = ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class)
            assertThat(api.accept(TaxonObservationsEnrichmentCommand("fast-fixture", listOf("FAST1"))).isRight()).isTrue()
        }
        jdbc.update("UPDATE species_enrichment SET batch_waiting_since = clock_timestamp() - interval '61 seconds' WHERE species_id = 'FAST1'")
        try {
            assertThat(downloadBlocked.await(8, TimeUnit.SECONDS)).isTrue()
            val token = tokenFor("quiz-while-post-blocked", roles = listOf("USER"))
            val payload = mapOf(
                "name" to "Quiz pendant le téléchargement",
                "visibility" to "PRIVATE",
                "species" to listOf("FAST1", "MISSING1", "MISSING2", "MISSING3").map {
                    mapOf("taxonId" to it, "observationIds" to emptyList<Long>())
                },
            )
            post("/api/v1/quizzes", payload, token).then().statusCode(201)
            assertThat(releaseDownload.count).isEqualTo(1L)
            val firstQuery = fastOffsets.poll(8, TimeUnit.SECONDS).orEmpty()
            val secondQuery = fastOffsets.poll(8, TimeUnit.SECONDS).orEmpty()
            assertThat(firstQuery.contains("offset=0") && secondQuery.contains("offset=1")).isTrue()
            assertThat("datasetKey" in firstQuery).isEqualTo(false)
            assertThat(await {
                jdbc.queryForObject("SELECT fast_state FROM species_enrichment WHERE species_id='FAST1'", String::class.java) == "REACHED"
            }).isTrue()
        } finally {
            releaseDownload.countDown()
        }
        assertThat(jdbc.queryForList(
            """
            SELECT m.url FROM observation o JOIN observation_media m ON m.observation_id = o.id
            WHERE o.gbif_id = 48566101
            """.trimIndent(),
            String::class.java,
        )).isEqualTo(listOf("https://example.test/first.jpg"))
    }

    private fun await(timeout: Int = 5_000, condition: () -> Boolean): Boolean = (1..(timeout / 25)).any {
        if (condition()) true else {
            Thread.sleep(25)
            false
        }
    }
}
