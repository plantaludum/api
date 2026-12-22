package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.sun.net.httpserver.HttpServer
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
 * `GET /api/v1/observations/random-images` end to end. GBIF is a stub that fails and counts every
 * call, because this route must never reach GBIF. Search fills are on, so that the absence of calls
 * comes from the route itself. The GBIF stub also gives this class its own application context, so
 * that the photo pool is built from the photos inserted here.
 */
class RandomImagesTest : BaseWebTest() {

    companion object {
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
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
            registry.add("observation.enrichment.search.enabled") { "true" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private var nextGbifId = 98_000_000L

    // The pool is built at the first request of this context, whichever test sends it, so every
    // test needs the photos inserted first. The database is shared, so they are inserted once.
    @BeforeEach
    fun insertPhotosOnce() {
        if (!seeded.compareAndSet(false, true)) return
        (1..12).forEach { insertPhoto("RAND$it") }
        insertPhoto("RANDFORBIDDEN", license = "UNKNOWN")
    }

    private fun insertPhoto(taxonId: String, license: String = "CC_BY") {
        val gbifId = nextGbifId++
        val id = jdbcClient.sql(
            "insert into observation (taxon_id, gbif_id, event_date, institution_code) " +
                "values (:taxon, :gbif, '2024-05-01', 'iNaturalist') returning id",
        ).param("taxon", taxonId).param("gbif", gbifId).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                "values (:observation, 'STILL_IMAGE', :url, :license, 'Jane Doe')",
        ).param("observation", id).param("url", "https://example.org/random-$gbifId.jpg").param("license", license).update()
    }

    @Test
    fun `a caller without a token gets 8 credited photos of distinct species by default, and GBIF is not called`() {
        val before = gbifCalls.get()

        val body = get("/api/v1/observations/random-images").then().statusCode(200).extract().jsonPath()

        val urls = body.getList<String>("url")
        assertThat(urls.size).isEqualTo(8)
        assertThat(urls.toSet().size).isEqualTo(8)
        assertThat(body.getList<String>("licenseType").none { it in setOf("UNKNOWN", "ALL_RIGHTS_RESERVED", "NO_DERIVATIVES") }).isTrue()
        assertThat(body.getList<String>("attributionText").all { it.contains(" — ") }).isTrue()
        assertThat(body.getList<Boolean>("allowsReuse").all { it }).isTrue()
        assertThat(gbifCalls.get()).isEqualTo(before)
    }

    @Test
    fun `an authenticated caller is served too, and a limit outside 1 to 20 answers 400`() {
        val token = tokenFor("token-random-images", roles = listOf("USER"))

        get("/api/v1/observations/random-images?limit=2", token).then().statusCode(200)
        listOf(0, 21).forEach { limit ->
            val body = get("/api/v1/observations/random-images?limit=$limit").then().statusCode(400).extract().jsonPath()
            assertThat(body.getString("code")).isEqualTo("VALIDATION_ERROR")
        }
    }
}
