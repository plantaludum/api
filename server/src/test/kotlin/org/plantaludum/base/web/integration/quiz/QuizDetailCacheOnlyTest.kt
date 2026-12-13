package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * The quiz detail with the default configuration (REF-01, Q10=B): a registered species without
 * cached images is UNAVAILABLE and GBIF is never called. The admin ingestion, which stays active,
 * sends the Catalogue of Life id with the Catalogue of Life checklist key.
 */
class QuizDetailCacheOnlyTest : BaseWebTest() {

    companion object {
        private val gbifCalls = AtomicInteger(0)
        private val gbifQueries: MutableList<String> = Collections.synchronizedList(mutableListOf())

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                gbifCalls.incrementAndGet()
                gbifQueries += exchange.requestURI.rawQuery.orEmpty()
                val body = """{"offset":0,"limit":20,"endOfRecords":true,"count":0,"results":[]}""".toByteArray()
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
            registry.add("observation.enrichment.detail.gbif-min-interval") { "0ms" }
        }
    }

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private fun registerTaxon(id: String, name: String) {
        jdbcTemplate.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) values (?, ?, ?, 'species', 'accepted') on conflict do nothing",
            id, "$name L.", name,
        )
    }

    @Test
    fun `a registered species without images is UNAVAILABLE and GBIF is not called`() {
        registerTaxon("CACHE1", "Cacheonly alba")
        val author = tokenFor("token-cache-only", subject = "cache-only-0001", roles = listOf("USER"))
        val quizId = post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Cache only detail",
                "visibility" to "GLOBAL",
                "species" to listOf("CACHE1", "2", "3", "4").map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            author,
        ).then().statusCode(201).extract().jsonPath().getString("id")
        val before = gbifCalls.get()

        val detail = get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().jsonPath()

        assertThat(detail.getString("species[0].observationsStatus")).isEqualTo("UNAVAILABLE")
        assertThat(gbifCalls.get()).isEqualTo(before)
    }

    @Test
    fun `the admin ingestion asks GBIF with the taxon id and the Catalogue of Life checklist`() {
        registerTaxon("CACHE2", "Cacheonly nigra")
        val admin = tokenFor("token-cache-only-admin", roles = listOf("ADMIN"))

        post("/api/v1/observations/taxa/CACHE2/ingest", emptyMap<String, Any>(), admin).then().statusCode(200)

        val query = gbifQueries.last { it.contains("taxonKey=CACHE2") }
        assertThat(query).contains("checklistKey=7ddf754f-d193-4cc9-b351-99906754a03b")
    }
}
