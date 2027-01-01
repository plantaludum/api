package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * `GET /api/v1/observations/taxa/{taxonId}/photos` end to end, on stored photos. The fetch asked
 * by this read is off in the test configuration, and GBIF is a stub that fails and counts every
 * call: nothing here may reach it. The database is shared across the web tests, so every test
 * uses its own taxon ids.
 */
class TaxonPhotosTest : BaseWebTest() {

    companion object {
        private val gbifCalls = AtomicInteger(0)
        private val nextGbifId = AtomicLong(961_000_000L)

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
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun path(taxonId: String, query: String = "") = "/api/v1/observations/taxa/$taxonId/photos$query"

    private fun read(taxonId: String, query: String = "", token: String? = null): JsonPath =
        get(path(taxonId, query), token).then().statusCode(200).extract().jsonPath()

    private fun JsonPath.ids(): List<Long> = getList<Number>("items.id").map { it.toLong() }

    /** One stored observation with one image per licence of [licenses], in this order; returns its id. */
    private fun insertObservation(
        taxonId: String,
        date: String,
        speciesTaxonId: String? = taxonId,
        licenses: List<String> = listOf("CC_BY"),
        time: String? = null,
        countryCode: String? = null,
        locality: String? = null,
        institutionCode: String? = null,
        rightsHolder: String? = "Jane Doe",
    ): Long {
        val gbifId = nextGbifId.getAndIncrement()
        val id = jdbcClient.sql(
            "insert into observation (taxon_id, species_taxon_id, gbif_id, event_date, event_time, country_code, locality, " +
                "institution_code, source_url, decimal_latitude, decimal_longitude) " +
                "values (:taxon, :species, :gbif, :date::date, :time::time, :country, :locality, :institution, :source, 40.4, -3.7) returning id",
        )
            .param("taxon", taxonId).param("species", speciesTaxonId).param("gbif", gbifId).param("date", date).param("time", time)
            .param("country", countryCode).param("locality", locality).param("institution", institutionCode)
            .param("source", "https://example.org/occurrence/$gbifId")
            .query(Long::class.java).single()
        licenses.forEachIndexed { index, license ->
            jdbcClient.sql(
                "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                    "values (:observation, 'STILL_IMAGE', :url, :license, :holder)",
            ).param("observation", id).param("url", "https://example.org/$gbifId-$index.jpg").param("license", license)
                .param("holder", rightsHolder).update()
        }
        return id
    }

    @Test
    fun `stored photos are served to a caller without a token, with their total, and GBIF is not reached`() {
        val ids = (1..5).map { insertObservation("PHOTOS-STORED", "2024-05-0$it") }
        val before = gbifCalls.get()

        val page = read("PHOTOS-STORED")

        assertThat(page.ids()).isEqualTo(ids.reversed())
        assertThat(page.getInt("page")).isEqualTo(0)
        assertThat(page.getInt("size")).isEqualTo(20)
        assertThat(page.getLong("totalElements")).isEqualTo(5L)
        assertThat(page.getInt("totalPages")).isEqualTo(1)
        assertThat(page.getBoolean("pending")).isEqualTo(false)
        assertThat(page.getMap<String, Any?>("").keys).isEqualTo(setOf("items", "page", "size", "totalElements", "totalPages", "pending"))
        assertThat(gbifCalls.get()).isEqualTo(before)
    }

    @Test
    fun `an id that no taxon has answers an empty page, not an error`() {
        val page = read("PHOTOS-NO-SUCH-TAXON")

        assertThat(page.getList<Any>("items")).isEmpty()
        assertThat(page.getLong("totalElements")).isEqualTo(0L)
        assertThat(page.getInt("totalPages")).isEqualTo(0)
        assertThat(page.getBoolean("pending")).isEqualTo(false)
    }

    @Test
    fun `the photo of a variety counts for its species`() {
        val ofSpecies = insertObservation("PHOTOS-SPECIES", "2024-05-01")
        val ofVariety = insertObservation("PHOTOS-VARIETY", "2024-05-02", speciesTaxonId = "PHOTOS-SPECIES")

        assertThat(read("PHOTOS-SPECIES").ids()).containsExactly(ofVariety, ofSpecies)
        assertThat(read("PHOTOS-VARIETY").ids()).containsExactly(ofVariety)
    }

    @Test
    fun `a complete record is served with its image, credit, date and place, without coordinates or source page`() {
        val id = insertObservation(
            "PHOTOS-COMPLETE", "2021-05-21", time = "10:59:13", countryCode = "ES",
            locality = "Marroquina, 28030 Madrid, España", institutionCode = "iNaturalist", rightsHolder = "Clara S. Melongena",
        )

        val item = read("PHOTOS-COMPLETE").getMap<String, Any?>("items[0]")

        assertThat(item.keys).isEqualTo(setOf("id", "image", "eventDate", "eventTime", "countryCode", "locality", "institutionCode"))
        assertThat((item["id"] as Number).toLong()).isEqualTo(id)
        assertThat(item["eventDate"]).isEqualTo("2021-05-21")
        assertThat(item["eventTime"]).isEqualTo("10:59:13")
        assertThat(item["countryCode"]).isEqualTo("ES")
        assertThat(item["locality"]).isEqualTo("Marroquina, 28030 Madrid, España")
        assertThat(item["institutionCode"]).isEqualTo("iNaturalist")
        @Suppress("UNCHECKED_CAST")
        val image = item["image"] as Map<String, Any?>
        assertThat(image.keys).isEqualTo(setOf("url", "attributionText", "licenseType", "rightsHolder"))
        assertThat(image["licenseType"]).isEqualTo("CC_BY")
        assertThat(image["rightsHolder"]).isEqualTo("Clara S. Melongena")
        assertThat(image["attributionText"]).isEqualTo("Clara S. Melongena — CC_BY")
        val body = get(path("PHOTOS-COMPLETE")).then().statusCode(200).extract().asString()
        assertThat(body).doesNotContain("example.org/occurrence")
        assertThat(body).doesNotContain("40.4")
    }

    @Test
    fun `a sparse record is served with its image and date, the unknown values null`() {
        insertObservation("PHOTOS-SPARSE", "2022-03-04", rightsHolder = null)

        val page = read("PHOTOS-SPARSE")

        assertThat(page.getString("items[0].eventDate")).isEqualTo("2022-03-04")
        assertThat(page.getString("items[0].image.url")).isEqualTo(
            jdbcClient.sql("select m.url from observation_media m join observation o on o.id = m.observation_id where o.taxon_id = 'PHOTOS-SPARSE'")
                .query(String::class.java).single(),
        )
        assertThat(page.getString("items[0].eventTime")).isNull()
        assertThat(page.getString("items[0].countryCode")).isNull()
        assertThat(page.getString("items[0].locality")).isNull()
        assertThat(page.getString("items[0].institutionCode")).isNull()
        assertThat(page.getString("items[0].image.rightsHolder")).isNull()
        assertThat(page.getMap<String, Any?>("items[0]").containsKey("countryCode")).isEqualTo(true)
    }

    @Test
    fun `an observation with two displayable photos gives one item, and one without a displayable photo gives none`() {
        val id = insertObservation("PHOTOS-TWO", "2024-05-01", licenses = listOf("ALL_RIGHTS_RESERVED", "CC_BY_NC", "CC0"))
        insertObservation("PHOTOS-TWO", "2024-05-02", licenses = listOf("ALL_RIGHTS_RESERVED"))
        val firstReusable = jdbcClient
            .sql("select url from observation_media where observation_id = :id and license_type = 'CC_BY_NC'")
            .param("id", id).query(String::class.java).single()

        val page = read("PHOTOS-TWO")

        assertThat(page.ids()).containsExactly(id)
        assertThat(page.getLong("totalElements")).isEqualTo(1L)
        assertThat(page.getString("items[0].image.url")).isEqualTo(firstReusable)
        assertThat(page.getString("items[0].image.licenseType")).isEqualTo("CC_BY_NC")
    }

    @Test
    fun `45 photos are served by pages of 20, the most recent first then the highest id, the same at each read`() {
        // 15 dates of 3 observations each: the order inside a date is the id, the highest first.
        val ids = (0 until 45).map { insertObservation("PHOTOS-PAGES", "2024-06-%02d".format(1 + it / 3)) }
        val expected = ids.chunked(3).reversed().flatMap { it.reversed() }

        val first = read("PHOTOS-PAGES")
        val again = read("PHOTOS-PAGES")
        val third = read("PHOTOS-PAGES", "?page=2")
        val after = read("PHOTOS-PAGES", "?page=3")

        assertThat(first.ids()).isEqualTo(expected.take(20))
        assertThat(first.getLong("totalElements")).isEqualTo(45L)
        assertThat(first.getInt("totalPages")).isEqualTo(3)
        assertThat(again.ids()).isEqualTo(first.ids())
        assertThat(third.ids()).isEqualTo(expected.drop(40))
        assertThat(after.getList<Any>("items")).isEmpty()
        assertThat(after.getLong("totalElements")).isEqualTo(45L)
        assertThat(after.getInt("page")).isEqualTo(3)
    }

    @Test
    fun `a size and a page out of range are brought back into range`() {
        repeat(3) { insertObservation("PHOTOS-CLAMP", "2024-07-0${it + 1}") }

        val large = read("PHOTOS-CLAMP", "?size=500&page=-4")
        val small = read("PHOTOS-CLAMP", "?size=0")

        assertThat(large.getInt("size")).isEqualTo(100)
        assertThat(large.getInt("page")).isEqualTo(0)
        assertThat(large.getList<Any>("items").size).isEqualTo(3)
        assertThat(small.getInt("size")).isEqualTo(1)
        assertThat(small.getList<Any>("items").size).isEqualTo(1)
        assertThat(small.getInt("totalPages")).isEqualTo(3)
    }

    @Test
    fun `a user without a role gets the same content as a caller without a token, and an expired token gets 401`() {
        insertObservation("PHOTOS-ACCESS", "2024-08-01")
        val user = tokenFor("token-taxon-photos-no-role")
        val expired = expiredTokenFor("token-taxon-photos-expired", roles = listOf("USER"))

        val anonymous = get(path("PHOTOS-ACCESS")).then().statusCode(200).extract().asString()
        val authenticated = get(path("PHOTOS-ACCESS"), user).then().statusCode(200).extract().asString()

        assertThat(authenticated).isEqualTo(anonymous)
        get(path("PHOTOS-ACCESS"), expired).then().statusCode(401)
        get(path("PHOTOS-ACCESS"), "token-taxon-photos-unknown").then().statusCode(401)
    }

    @Test
    fun `the other reads of the observations of a taxon stay closed`() {
        get("/api/v1/observations/taxa/PHOTOS-ACCESS/images").then().statusCode(401)
        get("/api/v1/observations/taxa/previews?taxonIds=PHOTOS-ACCESS").then().statusCode(401)
        post("/api/v1/observations/taxa/PHOTOS-ACCESS/photos", emptyMap<String, String>()).then().statusCode(401)
    }
}
