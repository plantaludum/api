package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationImportApi
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The `gbif-dataset-metadata` job against a stubbed GBIF, with a pass every 200 ms. The stub
 * either fails every registry call, withholds its answer, or answers. The occurrence search always
 * answers, with one occurrence of [ENRICHED_DATASET].
 *
 * The context starts while the registry fails. The tests run in order: each one leaves the
 * registry in the state the next one starts from.
 *
 * The context is closed after the class: a cached context would keep the job running on the
 * database that the other web tests share, and would mark their datasets.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DatasetInformationJobTest : BaseWebTest() {

    private enum class Registry { FAILS, WITHHOLDS, ANSWERS }

    companion object {
        private const val STORED_DATASET = "11111111-1111-4111-8111-111111111111"
        private const val IMPORTED_DATASET = "22222222-2222-4222-8222-222222222222"
        private const val ENRICHED_DATASET = "33333333-3333-4333-8333-333333333333"
        private const val ORGANIZATION = "44444444-4444-4444-8444-444444444444"

        @Volatile
        private var registry = Registry.FAILS
        private val registryCalls = CopyOnWriteArrayList<String>()

        private fun HttpExchange.answer(status: Int, body: String = "") {
            val bytes = body.toByteArray()
            responseHeaders.add("Content-Type", "application/json")
            sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
            close()
        }

        private fun HttpExchange.answerRegistry(body: String) {
            registryCalls += requestURI.path
            val deadline = System.currentTimeMillis() + 20_000
            while (registry == Registry.WITHHOLDS && System.currentTimeMillis() < deadline) Thread.sleep(20)
            if (registry == Registry.ANSWERS) answer(200, body) else answer(503)
        }

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            // A withheld registry answer must not block the occurrence search.
            executor = Executors.newCachedThreadPool()
            createContext("/v1/dataset/") { exchange ->
                val key = exchange.requestURI.path.substringAfterLast('/')
                exchange.answerRegistry(
                    """{"key":"$key","title":"Dataset $key","doi":"10.15468/${key.take(8)}","publishingOrganizationKey":"$ORGANIZATION",
                       "license":"http://creativecommons.org/licenses/by-nc/4.0/legalcode","citation":{"text":"Citation of $key"}}""",
                )
            }
            createContext("/v1/organization/") { exchange ->
                exchange.answerRegistry("""{"key":"$ORGANIZATION","title":"Publisher of the datasets"}""")
            }
            createContext("/v1/occurrence/search") { exchange ->
                exchange.answer(
                    200,
                    """{"offset":0,"limit":20,"endOfRecords":true,"count":1,"results":[{
                         "key":96500001,"datasetKey":"$ENRICHED_DATASET","eventDate":"2024-05-01","countryCode":"FR",
                         "basisOfRecord":"HUMAN_OBSERVATION","occurrenceStatus":"PRESENT","license":"CC_BY_4_0",
                         "media":[{"type":"StillImage","identifier":"https://example.org/enriched-96500001.jpg","rightsHolder":"Jane Doe",
                                   "license":"http://creativecommons.org/licenses/by/4.0/"}]}]}""",
                )
            }
            createContext("/") { exchange ->
                exchange.answer(200, """{"offset":0,"limit":20,"endOfRecords":true,"count":0,"results":[]}""")
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}" }
            registry.add("observation.enrichment.media.gbif-min-interval") { "0ms" }
            registry.add("observation.dataset-metadata.enabled") { "true" }
            registry.add("observation.dataset-metadata.period") { "PT0.2S" }
            registry.add("observation.dataset-metadata.retry-delay") { "PT0.3S" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @TempDir
    lateinit var dir: Path

    private class Dataset(val title: String?, val publisher: String?, val readAt: Any?, val nextReadAt: Any?, val displayable: Boolean)

    private fun dataset(key: String): Dataset? =
        jdbcClient.sql("select * from gbif_observation_dataset where dataset_key = :key").param("key", key)
            .query { rs, _ ->
                Dataset(
                    rs.getString("title"), rs.getString("publisher_name"), rs.getTimestamp("metadata_read_at"),
                    rs.getTimestamp("metadata_next_read_at"), rs.getBoolean("has_displayable_photo"),
                )
            }.list().singleOrNull()

    private fun observationsOf(datasetKey: String): Long =
        jdbcClient.sql(
            "select count(*) from observation o join gbif_observation_dataset d on d.id = o.dataset_id where d.dataset_key = :key",
        ).param("key", datasetKey).query(Long::class.java).single()

    private fun eventually(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Not reached within 20 s: $what" }
            Thread.sleep(50)
        }
    }

    private fun registerTaxon(id: String) {
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values (:id, :full, :name, 'species', 'accepted') on conflict do nothing",
        ).param("id", id).param("full", "Datasetia $id L.").param("name", "Datasetia $id").update()
    }

    private fun archiveOf(datasetKey: String, taxonId: String): Path {
        val occurrenceHeader =
            "gbifID\tdatasetKey\toccurrenceID\tlicense\trecordedBy\teventDate\teventTime\tcountryCode\tstateProvince\tlocality\t" +
                "verbatimLocality\tdecimalLatitude\tdecimalLongitude\tinstitutionCode\treferences\ttaxonKey\tacceptedTaxonKey"
        val mediaHeader = "gbifID\ttype\tformat\tidentifier\treferences\ttitle\tcreated\tcreator\tlicense\trightsHolder"
        val occurrences = (96_400_001L..96_400_003L).map { id ->
            listOf(
                id, datasetKey, "https://example.org/o/$id", "http://creativecommons.org/licenses/by/4.0/legalcode", "Alex",
                "2024-05-01T10:20:00", "", "FR", "", "", "", "48.85", "2.35", "Example", "", taxonId, "",
            ).joinToString("\t")
        }
        val medias = (96_400_001L..96_400_003L).map { id ->
            listOf(id, "StillImage", "image/jpeg", "https://example.org/imported-$id.jpg", "", "", "2024-05-01", "Alex", "Alex (cc-by)", "")
                .joinToString("\t")
        }
        val zip = dir.resolve("download.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            mapOf(
                "occurrence.txt" to (listOf(occurrenceHeader) + occurrences).joinToString("\n", postfix = "\n"),
                "multimedia.txt" to (listOf(mediaHeader) + medias).joinToString("\n", postfix = "\n"),
                "meta.xml" to "<archive/>",
            ).forEach { (name, content) ->
                out.putNextEntry(ZipEntry(name))
                out.write(content.toByteArray())
                out.closeEntry()
            }
        }
        return zip
    }

    @Test
    @Order(1)
    fun `the API started and serves requests while GBIF fails, and a stored dataset stays due for a later reading`() {
        jdbcClient.sql("insert into gbif_observation_dataset (dataset_key) values (:key)").param("key", STORED_DATASET).update()
        val observation = jdbcClient.sql(
            "insert into observation (taxon_id, gbif_id, event_date, dataset_id) " +
                "values ('DSJOB1', 96300001, '2024-05-01', (select id from gbif_observation_dataset where dataset_key = :key)) returning id",
        ).param("key", STORED_DATASET).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type) " +
                "values (:id, 'STILL_IMAGE', 'https://example.org/stored-96300001.jpg', 'CC_BY')",
        ).param("id", observation).update()

        eventually("a failed reading of the stored dataset") { dataset(STORED_DATASET)?.nextReadAt != null }
        get("/api/v1/status").then().statusCode(204)
        get("/api/v1/feed").then().statusCode(200)
        get("/api/v1/observations/random-images?limit=1").then().statusCode(200)

        eventually("the mark of the stored dataset") { dataset(STORED_DATASET)!!.displayable }
        val stored = dataset(STORED_DATASET)!!
        assertThat(stored.title).isNull()
        assertThat(stored.readAt).isNull()
        assertThat(registryCalls.contains("/v1/dataset/$STORED_DATASET")).isTrue()
    }

    @Test
    @Order(2)
    fun `an archive import stores observations of a new dataset while GBIF withholds every answer, then the dataset is read`() {
        registry = Registry.WITHHOLDS
        registerTaxon("DSJOB2")

        val imported = runBlocking {
            ModuleApiRegistry.require(ObservationImportApi::class).importDwca(ImportDwcaCommand(archiveOf(IMPORTED_DATASET, "DSJOB2").toString()))
        }

        assertThat(imported.isRight()).isTrue()
        assertThat(observationsOf(IMPORTED_DATASET)).isEqualTo(3L)
        assertThat(registry).isEqualTo(Registry.WITHHOLDS)
        val unread = dataset(IMPORTED_DATASET)
        assertThat(unread).isNotNull()
        assertThat(unread!!.title).isNull()
        assertThat(unread.readAt).isNull()

        registry = Registry.ANSWERS

        eventually("the reading of the imported dataset") { dataset(IMPORTED_DATASET)!!.readAt != null }
        val read = dataset(IMPORTED_DATASET)!!
        assertThat(read.title).isEqualTo("Dataset $IMPORTED_DATASET")
        assertThat(read.publisher).isEqualTo("Publisher of the datasets")
        eventually("the reading of the dataset stored before") { dataset(STORED_DATASET)!!.title == "Dataset $STORED_DATASET" }
        eventually("the mark of the imported dataset") { dataset(IMPORTED_DATASET)!!.displayable }
    }

    @Test
    @Order(3)
    fun `an enrichment stores an observation of a new dataset while GBIF withholds every dataset answer, then the dataset is read`() {
        registry = Registry.WITHHOLDS
        registerTaxon("DSJOB3")
        val admin = tokenFor("token-dataset-job-admin", roles = listOf("ADMIN"))

        val ingested = post("/api/v1/observations/taxa/DSJOB3/ingest?limit=1", emptyMap<String, String>(), admin)
            .then().statusCode(200).extract().jsonPath().getInt("ingestedCount")

        assertThat(ingested).isEqualTo(1)
        assertThat(observationsOf(ENRICHED_DATASET)).isEqualTo(1L)
        assertThat(registry).isEqualTo(Registry.WITHHOLDS)
        assertThat(dataset(ENRICHED_DATASET)!!.title).isNull()

        registry = Registry.ANSWERS

        eventually("the reading of the enriched dataset") { dataset(ENRICHED_DATASET)!!.readAt != null }
        assertThat(dataset(ENRICHED_DATASET)!!.title).isEqualTo("Dataset $ENRICHED_DATASET")
    }
}
