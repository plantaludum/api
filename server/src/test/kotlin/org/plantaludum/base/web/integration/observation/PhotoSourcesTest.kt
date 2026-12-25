package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * `GET /api/v1/observations/photo-sources` end to end. GBIF is a stub that fails and counts every
 * call, because this route must never reach GBIF. The dataset job is off, so the datasets and
 * their marks are written here. The database is shared across the web tests: the datasets that
 * other classes left marked are unmarked first, so that the totals are those of this class, and a
 * dataset that another class already stored is overwritten.
 */
class PhotoSourcesTest : BaseWebTest() {

    companion object {
        private const val PATH = "/api/v1/observations/photo-sources"
        private const val INATURALIST = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"
        private const val PLANTNET = "7a3679ef-5582-4aaa-81f0-8c2545cafc81"
        private const val NEVER_READ = "00000000-0000-4000-8000-00000000cafe"
        private const val WITHOUT_PHOTO = "00000000-0000-4000-8000-00000000dead"

        private val gbifCalls = AtomicInteger(0)
        private val seeded = AtomicBoolean(false)

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                gbifCalls.incrementAndGet()
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}" }
            // 5 tests send fewer than 100 requests from the one address every test client has.
            registry.add("plantaludum.rate-limit.photo-sources.requests") { "100" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun insertDataset(
        key: String,
        title: String? = null,
        doi: String? = null,
        publisher: String? = null,
        license: String? = null,
        citation: String? = null,
        displayable: Boolean = true,
    ) {
        jdbcClient.sql(
            """
            insert into gbif_observation_dataset (dataset_key, title, doi, publisher_name, license, citation, has_displayable_photo)
            values (:key, :title, :doi, :publisher, :license, :citation, :displayable)
            on conflict (dataset_key) do update set title = excluded.title, doi = excluded.doi,
                publisher_name = excluded.publisher_name, license = excluded.license, citation = excluded.citation,
                has_displayable_photo = excluded.has_displayable_photo
            """.trimIndent(),
        ).param("key", key).param("title", title).param("doi", doi).param("publisher", publisher)
            .param("license", license).param("citation", citation).param("displayable", displayable).update()
    }

    // 45 sources: iNaturalist, Pl@ntNet, 42 numbered ones and one never read. One more dataset has
    // no displayable photo.
    @BeforeEach
    fun insertDatasetsOnce() {
        if (!seeded.compareAndSet(false, true)) return
        jdbcClient.sql("update gbif_observation_dataset set has_displayable_photo = false").update()
        insertDataset(
            INATURALIST, "iNaturalist Research-grade Observations", "10.15468/ab3s5x", "iNaturalist.org",
            "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
            "iNaturalist contributors, iNaturalist (2026). Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25.",
        )
        insertDataset(PLANTNET, "pl@ntNet observations", doi = null, publisher = "Pl@ntNet", license = "UNSPECIFIED")
        (1..42).forEach { insertDataset("00000000-0000-4000-8000-%012d".format(it), "Source %02d".format(it)) }
        insertDataset(NEVER_READ)
        insertDataset(WITHOUT_PHOTO, "Without a displayable photo", displayable = false)
    }

    private fun sources(query: String = "", token: String? = null): JsonPath =
        get("$PATH$query", token).then().statusCode(200).extract().jsonPath()

    @Test
    fun `a caller without a token gets the first 20 of the 45 sources in order, and GBIF is not called`() {
        val before = gbifCalls.get()

        val body = sources()

        assertThat(body.getList<String>("items.title").take(3))
            .containsExactly("iNaturalist Research-grade Observations", "pl@ntNet observations", "Source 01")
        assertThat(body.getList<String>("items").size).isEqualTo(20)
        assertThat(listOf(body.getInt("page"), body.getInt("size"), body.getInt("totalElements"), body.getInt("totalPages")))
            .containsExactly(0, 20, 45, 3)
        assertThat(body.getList<String>("items.datasetKey").contains(WITHOUT_PHOTO)).isEqualTo(false)
        assertThat(gbifCalls.get()).isEqualTo(before)
    }

    @Test
    fun `a source carries its information and its DOI address, or its GBIF page and no licence code`() {
        val body = sources()

        assertThat(body.getMap<String, Any?>("items[0]")).isEqualTo(
            mapOf(
                "datasetKey" to INATURALIST,
                "title" to "iNaturalist Research-grade Observations",
                "publisher" to "iNaturalist.org",
                "doi" to "10.15468/ab3s5x",
                "licenseType" to "CC_BY_NC",
                "citation" to "iNaturalist contributors, iNaturalist (2026). Occurrence dataset https://doi.org/10.15468/ab3s5x " +
                    "accessed via GBIF.org on 2026-12-25.",
                "url" to "https://doi.org/10.15468/ab3s5x",
            ),
        )
        assertThat(body.getMap<String, Any?>("items[1]")).isEqualTo(
            mapOf(
                "datasetKey" to PLANTNET,
                "title" to "pl@ntNet observations",
                "publisher" to "Pl@ntNet",
                "url" to "https://www.gbif.org/dataset/$PLANTNET",
            ),
        )
    }

    @Test
    fun `a dataset never read comes last, with its key and its GBIF page only`() {
        val body = sources("?page=2")

        assertThat(body.getList<String>("items").size).isEqualTo(5)
        assertThat(body.getMap<String, Any?>("items[4]"))
            .isEqualTo(mapOf("datasetKey" to NEVER_READ, "url" to "https://www.gbif.org/dataset/$NEVER_READ"))
    }

    @Test
    fun `a size of 500 is brought back to 100, a negative page to 0, and a page after the last one is empty`() {
        val clamped = sources("?page=-1&size=500")
        val after = sources("?page=7&size=20")
        val smallest = sources("?size=0")

        assertThat(listOf(clamped.getInt("page"), clamped.getInt("size"), clamped.getList<String>("items").size)).containsExactly(0, 100, 45)
        assertThat(after.getList<String>("items")).isEmpty()
        assertThat(listOf(after.getInt("page"), after.getInt("totalElements"), after.getInt("totalPages"))).containsExactly(7, 45, 3)
        assertThat(listOf(smallest.getInt("size"), smallest.getList<String>("items").size)).containsExactly(1, 1)
    }

    @Test
    fun `an authenticated caller gets the same content, and the neighbouring routes still need a token`() {
        val token = tokenFor("token-photo-sources", roles = listOf("USER"))

        assertThat(sources(token = token).getList<String>("items.datasetKey")).isEqualTo(sources().getList<String>("items.datasetKey"))
        get("$PATH/$INATURALIST").then().statusCode(401)
        get("/api/v1/observations/taxa/previews?taxonIds=3W7ZK").then().statusCode(401)
        post(PATH, emptyMap<String, String>()).then().statusCode(401)
        assertThat(get("$PATH/").then().extract().statusCode() in setOf(401, 404)).isEqualTo(true)
    }
}
