package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.doesNotContain
import assertk.assertions.isLessThan
import assertk.assertions.isNotNull
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoIn
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * `GET /api/v1/taxons/search` end to end. GBIF is a local stub that records the taxon of each call
 * and can be slow or failing for chosen taxa. Taxa are inserted with SQL: registering them through
 * `POST /api/v1/taxons` would also start the observation pre-warm, which writes the image cache
 * that these tests set up themselves. Each test uses its own canonical-name prefix, because the
 * Testcontainers database is shared across test classes. A search queues fills for the results
 * without image, so the call assertions are about the taxa of the test, not about a global count.
 */
class TaxonSearchTest : BaseWebTest() {

    companion object {
        private val calledTaxa = ConcurrentLinkedQueue<String>()
        private val slowTaxa = ConcurrentHashMap.newKeySet<String>()
        private val failingTaxa = ConcurrentHashMap.newKeySet<String>()
        private val nextGbifId = AtomicLong(980_000_000)

        private const val SLOW_MILLIS = 3_000L

        private val record: String =
            requireNotNull(TaxonSearchTest::class.java.getResource("/gbif/inaturalist-search.json")).readText()

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
            createContext("/") { exchange ->
                val taxon = exchange.requestURI.query.split("&").first { it.startsWith("taxonKey=") }.substringAfter("=")
                calledTaxa += taxon
                if (taxon in slowTaxa) Thread.sleep(SLOW_MILLIS)
                if (taxon in failingTaxa) {
                    exchange.sendResponseHeaders(500, -1)
                    exchange.close()
                    return@createContext
                }
                // Only the slow taxa get a picture, each with a GBIF id of its own.
                val body = if (taxon in slowTaxa) {
                    record.replace("5153030374", nextGbifId.incrementAndGet().toString())
                } else {
                    """{"offset":0,"limit":20,"endOfRecords":true,"count":0,"results":[]}"""
                }.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun gbifStub(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
            registry.add("observation.enrichment.search.enabled") { "true" }
            registry.add("observation.enrichment.media.gbif-min-interval") { "0ms" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private val user by lazy { tokenFor("token-taxon-search", subject = "taxon-search-0001", roles = listOf("USER")) }

    private fun insertTaxon(id: Long, canonical: String, vernacular: String? = null, rank: String = "species") {
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, scientific_name_authorship, rank, status) " +
                "values (:id, :full, :canonical, 'L.', :rank, 'accepted')"
        )
            .param("id", id.toString()).param("full", "$canonical L.").param("canonical", canonical).param("rank", rank)
            .update()
        if (vernacular != null) insertVernacular(id, "fra", vernacular)
    }

    private fun insertVernacular(taxonId: Long, language: String, name: String, preferred: Boolean = true) {
        jdbcClient.sql("insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (:id, :language, :name, :preferred)")
            .param("id", taxonId.toString()).param("language", language).param("name", name).param("preferred", preferred)
            .update()
    }

    private fun insertImages(taxonId: Long, count: Int) = repeat(count) { index ->
        val gbifId = taxonId * 100 + index
        val observationId = jdbcClient.sql(
            """
            insert into observation (taxon_id, gbif_id, event_date, institution_code)
            values (:taxon, :gbif, '2024-05-01', 'iNaturalist')
            returning id
            """.trimIndent()
        ).param("taxon", taxonId.toString()).param("gbif", gbifId).query(Long::class.java).single()
        jdbcClient.sql(
            """
            insert into observation_media (observation_id, type, url, license_type)
            values (:observation, 'STILL_IMAGE', :url, 'CC_BY')
            """.trimIndent()
        ).param("observation", observationId).param("url", "https://example.org/$gbifId.jpg").update()
    }

    private fun search(query: String, token: String? = user, acceptLanguage: String? = "fr") =
        get(if (query.isEmpty()) "/api/v1/taxons/search" else "/api/v1/taxons/search?$query", token, acceptLanguage)

    private fun page(query: String, acceptLanguage: String? = "fr"): JsonPath =
        search(query, acceptLanguage = acceptLanguage).then().statusCode(200).extract().jsonPath()

    // Test ids are numeric strings, read back as numbers to keep the assertions short.
    private fun JsonPath.ids(): List<Long> = getList<String>("items.id").map { it.toLong() }

    @Test
    fun `matches the canonical name and the French name`() {
        insertTaxon(920_001, "Tsamatch papaver", vernacular = "Coquelicot tsamatchfr")
        insertTaxon(920_002, "Tsamatch bellis")

        assertThat(page("q=tsamatch").ids()).containsExactly(920_002L, 920_001L)
        assertThat(page("q=tsamatch pap").ids()).containsExactly(920_001L)
        assertThat(page("q=tsamatchfr").ids()).containsExactly(920_001L)
    }

    @Test
    fun `ignores case and accents`() {
        insertTaxon(920_011, "Tsbaccent perennis", vernacular = "Pâquerette tsbaccent")

        val json = page("q=PAQUERETTE TSBACCENT")

        assertThat(json.ids()).containsExactly(920_011L)
        assertThat(json.getString("items[0].vernacularName")).isEqualTo("Pâquerette tsbaccent")
        assertThat(json.getString("items[0].scientificName")).isEqualTo("Tsbaccent perennis")
        assertThat(json.getString("items[0].scientificNameFull")).isEqualTo("Tsbaccent perennis L.")
    }

    @Test
    fun `an invalid search is a 400`() {
        search("q=").then().statusCode(400)
        search("q=  ").then().statusCode(400)
        search("q=a").then().statusCode(400)
        search("").then().statusCode(400)
        // A non-numeric id fails Spring's conversion before the controller, so only the status is
        // part of the contract here, not the error body.
        search("q=papaver&excludeTaxonIds=abc").then().statusCode(400)
        val tooMany = (1..11).joinToString("&") { "excludeTaxonIds=$it" }
        val body = search("q=papaver&$tooMany").then().statusCode(400).extract().jsonPath()
        assertThat(body.getString("code")).isEqualTo("VALIDATION_ERROR")
    }

    @Test
    fun `ten excluded ids are accepted`() {
        val ten = (1..10).joinToString("&") { "excludeTaxonIds=$it" }
        search("q=papaver&$ten").then().statusCode(200)
    }

    @Test
    fun `an anonymous caller gets 401`() {
        search("q=papaver", token = null).then().statusCode(401)
    }

    @Test
    fun `pages are clamped and counted`() {
        (1L..7L).forEach { insertTaxon(920_100 + it, "Tsfpage $it") }

        val first = page("q=tsfpage&size=5")
        val second = page("q=tsfpage&size=5&page=1")
        val clamped = page("q=tsfpage&size=500&page=-3")

        assertThat(first.ids()).containsExactly(920_101L, 920_102L, 920_103L, 920_104L, 920_105L)
        assertThat(first.getLong("totalElements")).isEqualTo(7L)
        assertThat(first.getInt("totalPages")).isEqualTo(2)
        assertThat(second.ids()).containsExactly(920_106L, 920_107L)
        assertThat(clamped.getInt("page")).isEqualTo(0)
        assertThat(clamped.getInt("size")).isEqualTo(100)
    }

    @Test
    fun `serves one cached preview image per taxon without asking GBIF for it`() {
        insertTaxon(920_021, "Tsgmedia alpha")
        insertTaxon(920_022, "Tsgmedia beta")
        insertTaxon(920_023, "Tsgmedia gamma")
        insertImages(920_021, 4)
        insertImages(920_022, 1)
        val json = page("q=tsgmedia")

        fun url(id: Long) = json.getString("items.find { it.id == '$id' }.previewMedia.url")
        // The first image of the quiz detail selection: the oldest cached observation.
        assertThat(url(920_021)).isEqualTo("https://example.org/92002100.jpg")
        assertThat(json.getString("items.find { it.id == '920021' }.previewMedia.licenseType")).isEqualTo("CC_BY")
        assertThat(url(920_022)).isEqualTo("https://example.org/92002200.jpg")
        assertThat(json.get<Any?>("items.find { it.id == '920023' }.previewMedia")).isNull()
        assertThat(json.getString("items.find { it.id == '920021' }.previewStatus")).isEqualTo("READY")
        assertThat(json.getString("items.find { it.id == '920023' }.previewStatus")).isEqualTo("PENDING")
        assertThat(json.getMap<String, Any?>("items[0]").containsKey("media")).isEqualTo(false)
        assertThat(calledTaxa).doesNotContain("920021")
        assertThat(calledTaxa).doesNotContain("920022")
    }

    @Test
    fun `an unknown term is an empty page, never a 404`() {
        val json = page("q=tshnothingmatches")

        assertThat(json.getList<Any>("items")).isEmpty()
        assertThat(json.getLong("totalElements")).isEqualTo(0L)
    }

    @Test
    fun `results keep the same order from one search to the next`() {
        insertTaxon(920_033, "Tsiorder Beta")
        insertTaxon(920_032, "Tsiorder alpha")
        insertTaxon(920_031, "tsiorder alpha")

        // The shortest matching name first, then the lower-cased canonical name, then the id.
        assertThat(page("q=tsiorder").ids()).containsExactly(920_033L, 920_031L, 920_032L)
        assertThat(page("q=tsiorder").ids()).containsExactly(920_033L, 920_031L, 920_032L)
    }

    @Test
    fun `excluded taxa leave the page and the total, and the next ones fill it`() {
        (1L..8L).forEach { insertTaxon(920_200 + it, "Tsjexcl $it") }

        val json = page("q=tsjexcl&size=5&excludeTaxonIds=920201&excludeTaxonIds=920203")

        assertThat(json.ids()).containsExactly(920_202L, 920_204L, 920_205L, 920_206L, 920_207L)
        assertThat(json.getLong("totalElements")).isEqualTo(6L)
    }

    @Test
    fun `the search path is not read as a taxon id`() {
        // GET /taxons/{id} can never answer 200 for "search", so a page body proves the route.
        val json = page("q=tsknomatch")

        assertThat(json.getMap<String, Any>("").keys).containsExactlyInAnyOrder("items", "page", "size", "totalElements", "totalPages")
    }

    @Test
    fun `a taxon registered through the admin endpoint is found by its French name`() {
        val admin = tokenFor("token-taxon-search-admin", roles = listOf("ADMIN"))
        val dto = TaxonDtoIn(
            id = "920301",
            scientificName = ScientificNameDtoIn(full = "Tsmadmin rhoeas L.", canonical = "Tsmadmin rhoeas", authorship = "L."),
            classification = ClassificationDtoIn(kingdom = "Plantae"),
            vernacularName = "Coquelicot tsmadmin",
        )
        post("/api/v1/taxons", dto, admin).then().statusCode(200)

        val json = page("q=coquelicot tsmadmin")

        assertThat(json.ids()).containsExactly(920_301L)
        assertThat(json.getString("items[0].classification.kingdom")).isEqualTo("Plantae")
    }

    @Test
    fun `only species are returned, with the same page shape`() {
        insertTaxon(920_401, "Tsrank", rank = "genus")
        insertTaxon(920_402, "Tsrank alba")
        insertTaxon(920_403, "Tsrank alba var. minor", rank = "variety")

        val json = page("q=tsrank")

        assertThat(json.ids()).containsExactly(920_402L)
        assertThat(json.getLong("totalElements")).isEqualTo(1L)
        assertThat(json.getMap<String, Any>("").keys).containsExactlyInAnyOrder("items", "page", "size", "totalElements", "totalPages")
    }

    @Test
    fun `an excluded id that is not a taxon id is a 400`() {
        search("q=tsknomatch&excludeTaxonIds=not-an-id").then().statusCode(400)
    }

    @Test
    fun `names are served in the requested language, else in English, else not at all`() {
        insertTaxon(920_501, "Tslang alpha", vernacular = "Coquelicot tslang")
        insertVernacular(920_501, "eng", "Corn poppy tslang")
        insertVernacular(920_501, "deu", "Klatschmohn tslang")
        insertTaxon(920_502, "Tslang beta")
        insertVernacular(920_502, "und", "Mystery tslang")

        // `beta` has the shorter name, so it comes first.
        fun names(language: String?) = page("q=tslang", language).getList<String?>("items.vernacularName")

        assertThat(names("de-DE")).containsExactly(null, "Klatschmohn tslang")
        listOf(null, "!!!", "*", "qq", "it").forEach { header ->
            assertThat(names(header), name = "header $header").containsExactly(null, "Corn poppy tslang")
        }
    }

    @Test
    fun `the search varies by language`() {
        search("q=tsknomatch").then().statusCode(200).extract().response().assertVariesByLanguage()
    }

    private fun statuses(vararg ids: Long): List<String> =
        get("/api/v1/observations/taxa/previews?" + ids.joinToString("&") { "taxonIds=$it" }, user)
            .then().statusCode(200).extract().jsonPath().getList("previewStatus")

    private fun awaitStatuses(expected: String, vararg ids: Long) {
        val deadline = System.currentTimeMillis() + 30_000
        var current = statuses(*ids)
        while (current.any { it != expected } && System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
            current = statuses(*ids)
        }
        assertThat(current).containsExactly(*Array(ids.size) { expected })
    }

    @Test
    fun `a slow GBIF does not delay the search, and the images follow`() {
        insertTaxon(920_601, "Tslow alpha")
        insertTaxon(920_602, "Tslow beta")
        slowTaxa += listOf("920601", "920602")
        page("q=tswarmup&includePreview=false")

        val start = System.currentTimeMillis()
        val first = page("q=tslow")
        val elapsed = System.currentTimeMillis() - start

        assertThat(elapsed).isLessThan(1_000L)
        assertThat(first.getList<String>("items.previewStatus")).containsExactly("PENDING", "PENDING")

        awaitStatuses("READY", 920_601, 920_602)
        val calls = calledTaxa.count { it in setOf("920601", "920602") }

        val second = page("q=tslow")

        assertThat(second.getList<String>("items.previewStatus")).containsExactly("READY", "READY")
        assertThat(second.getString("items[0].previewMedia.url")).isNotNull()
        assertThat(calledTaxa.count { it in setOf("920601", "920602") }).isEqualTo(calls)
    }

    @Test
    fun `a failing GBIF leaves the search working and the image UNAVAILABLE`() {
        insertTaxon(920_611, "Tsdown alpha")
        failingTaxa += "920611"

        val json = page("q=tsdown")

        assertThat(json.getList<String>("items.previewStatus")).containsExactly("PENDING")
        awaitStatuses("UNAVAILABLE", 920_611)
        assertThat(page("q=tsdown").getList<String>("items.previewStatus")).containsExactly("UNAVAILABLE")
    }

    @Test
    fun `without previews nothing is read nor fetched`() {
        insertTaxon(920_621, "Tsnoprev alpha")
        insertImages(920_621, 1)
        insertTaxon(920_622, "Tsnoprev beta")

        val json = page("q=tsnoprev&includePreview=false")

        assertThat(json.getList<String>("items.previewStatus")).containsExactly("UNAVAILABLE", "UNAVAILABLE")
        assertThat(json.getList<Any?>("items.previewMedia")).containsExactly(null, null)
        assertThat(statuses(920_622)).containsExactly("UNAVAILABLE")
        assertThat(calledTaxa).doesNotContain("920622")
    }
}
