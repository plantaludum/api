package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import com.sun.net.httpserver.HttpServer
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * The fetch asked by `GET /api/v1/observations/taxa/{taxonId}/photos`, which this class turns on.
 * GBIF is a local HTTP stub that records its queries and can be made to fail. The fills of the
 * quiz detail stay off, as shipped. Every test uses its own taxon ids, because the database is
 * shared across the web tests.
 */
class TaxonPhotosFetchTest : BaseWebTest() {

    companion object {
        private val gbifQueries: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val gbifDown = AtomicBoolean(false)
        private val nextGbifId = AtomicLong(962_000_000L)
        // The occurrence gets a key of its own: other classes store the one of the file in the
        // shared database, and a stored occurrence is not stored again for another taxon.
        private val gbifResponse: String =
            requireNotNull(TaxonPhotosFetchTest::class.java.getResource("/gbif/inaturalist-search.json")).readText()
                .replace("5153030374", "5153962001")

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                gbifQueries += exchange.requestURI.rawQuery.orEmpty()
                if (gbifDown.get()) {
                    exchange.sendResponseHeaders(500, -1)
                    exchange.close()
                } else {
                    val body = gbifResponse.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
            registry.add("observation.enrichment.media.gbif-min-interval") { "0ms" }
            registry.add("observation.enrichment.photos.enabled") { "true" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun read(taxonId: String, query: String = ""): JsonPath =
        get("/api/v1/observations/taxa/$taxonId/photos$query").then().statusCode(200).extract().jsonPath()

    private fun registerSpecies(id: String, name: String) {
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values (:id, :full, :canonical, 'species', 'accepted') on conflict (id) do nothing",
        ).param("id", id).param("full", "$name L.").param("canonical", name).update()
    }

    private fun insertPhoto(taxonId: String, date: String) {
        val gbifId = nextGbifId.getAndIncrement()
        val id = jdbcClient.sql(
            "insert into observation (taxon_id, species_taxon_id, gbif_id, event_date) values (:taxon, :taxon, :gbif, :date::date) returning id",
        ).param("taxon", taxonId).param("gbif", gbifId).param("date", date).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                "values (:observation, 'STILL_IMAGE', :url, 'CC_BY', 'Jane Doe')",
        ).param("observation", id).param("url", "https://example.org/$gbifId.jpg").update()
    }

    private fun queriesFor(taxonId: String) = gbifQueries.count { "taxonKey=$taxonId" in it }

    private fun lastOutcome(taxonId: String): String? =
        jdbcClient.sql("select last_outcome from taxon_media_refresh where taxon_id = :id").param("id", taxonId)
            .query(String::class.java).optional().orElse(null)

    /** Waits for the fetch of [taxonId] to record its attempt, which it does when it ends. */
    private fun awaitFetch(taxonId: String): String {
        repeat(80) {
            lastOutcome(taxonId)?.let { return it }
            Thread.sleep(250)
        }
        error("the fetch of $taxonId did not end")
    }

    @Test
    fun `a registered species without photos is served the photos that GBIF returns, then from the storage`() {
        registerSpecies("PHF001", "Photofetch alba")

        var page = read("PHF001")
        // The wait normally covers the fetch; a slow machine gets a pending empty page and reads again.
        repeat(20) {
            if (page.getList<Any>("items").isNotEmpty()) return@repeat
            assertThat(page.getBoolean("pending") || lastOutcome("PHF001") != null).isEqualTo(true)
            Thread.sleep(250)
            page = read("PHF001")
        }

        assertThat(page.getList<Any>("items").size).isEqualTo(1)
        assertThat(page.getLong("totalElements")).isEqualTo(1L)
        assertThat(page.getString("items[0].image.url"))
            .isEqualTo("https://inaturalist-open-data.s3.amazonaws.com/photos/130428850/original.jpeg")
        assertThat(page.getString("items[0].image.rightsHolder")).isEqualTo("Clara S. Melongena")
        assertThat(page.getString("items[0].eventDate")).isEqualTo("2021-05-21")
        assertThat(page.getString("items[0].countryCode")).isEqualTo("ES")
        assertThat(page.getString("items[0].locality")).isEqualTo("Marroquina, 28030 Madrid, España")
        assertThat(awaitFetch("PHF001")).isEqualTo("REFRESHED")
        val calls = queriesFor("PHF001")
        assertThat(calls).isGreaterThan(0)

        val again = read("PHF001")

        assertThat(again.getList<Any>("items").size).isEqualTo(1)
        assertThat(again.getBoolean("pending")).isEqualTo(false)
        assertThat(queriesFor("PHF001")).isEqualTo(calls)
    }

    @Test
    fun `an id that the taxonomic reference does not hold, and a second page, never reach GBIF`() {
        registerSpecies("PHF002", "Photofetch beta")

        val unknown = read("PHF-UNREGISTERED")
        val secondPage = read("PHF002", "?page=1")

        assertThat(unknown.getList<Any>("items")).isEmpty()
        assertThat(unknown.getBoolean("pending")).isEqualTo(false)
        assertThat(secondPage.getList<Any>("items")).isEmpty()
        assertThat(secondPage.getBoolean("pending")).isEqualTo(false)
        Thread.sleep(500)
        assertThat(queriesFor("PHF-UNREGISTERED")).isEqualTo(0)
        assertThat(queriesFor("PHF002")).isEqualTo(0)
        assertThat(lastOutcome("PHF002")).isEqualTo(null)
    }

    @Test
    fun `stored photos are served without waiting while GBIF is unavailable, and a failed fetch is not asked again`() {
        registerSpecies("PHF003", "Photofetch gamma")
        (1..5).forEach { insertPhoto("PHF003", "2024-05-0$it") }
        registerSpecies("PHF004", "Photofetch delta")
        gbifDown.set(true)
        try {
            val started = System.nanoTime()
            val page = read("PHF003")
            val elapsedMs = (System.nanoTime() - started) / 1_000_000

            assertThat(page.getList<Any>("items").size).isEqualTo(5)
            assertThat(page.getLong("totalElements")).isEqualTo(5L)
            // Well under the 4 s that a read of a species without photos may wait.
            assertThat(elapsedMs).isLessThan(3_000L)
            assertThat(awaitFetch("PHF003")).isEqualTo("FAILED")

            val empty = read("PHF004")
            assertThat(empty.getList<Any>("items")).isEmpty()
            assertThat(empty.getLong("totalElements")).isEqualTo(0L)
            assertThat(awaitFetch("PHF004")).isEqualTo("FAILED")

            val calls = queriesFor("PHF003")
            val again = read("PHF003")
            assertThat(again.getList<Any>("items").size).isEqualTo(5)
            assertThat(again.getBoolean("pending")).isEqualTo(false)
            Thread.sleep(300)
            assertThat(queriesFor("PHF003")).isEqualTo(calls)
        } finally {
            gbifDown.set(false)
        }
    }
}
