package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.TestPropertySource
import org.springframework.test.annotation.DirtiesContext
import kotlinx.coroutines.runBlocking

@TestPropertySource(properties = [
    "observation.taxon-observations-enrichment.enabled=true",
    "observation.gbif.base-url=http://127.0.0.1:1",
    "observation.ingest.gbif.username=",
    "observation.ingest.gbif.password=",
])
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Order(Int.MAX_VALUE - 1)
class QuizTaxonsObservationsEnrichmentFlowIntegrationTest : BaseWebTest() {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Test
    fun `authenticated creation returns the existing 201 and is delivered without GBIF credentials`() {
        val token = tokenFor("quiz-enrichment-flow", roles = listOf("USER"))
        val body = mapOf(
            "name" to "Quiz sans compte GBIF",
            "visibility" to "PRIVATE",
            "species" to listOf("MISSING-A", "MISSING-B", "MISSING-C", "MISSING-D").map {
                mapOf("taxonId" to it, "observationIds" to emptyList<Long>())
            },
        )
        val response = post("/api/v1/quizzes", body, token).then().statusCode(201).extract()
        val json = response.jsonPath()
        val id = json.getString("id")
        val fields = json.getMap<String, Any>("").keys
        assertThat(fields.any { it.contains("enrichment", ignoreCase = true) || it.contains("import", ignoreCase = true) })
            .isFalse()
        assertThat(json.getString("visibility")).isEqualTo("PRIVATE")
        get("/api/v1/quizzes/$id", token).then().statusCode(200)
        val delivered = (1..100).any {
            val receipt = jdbc.queryForObject("SELECT count(*) FROM taxon_observations_enrichment_request WHERE source_id = ?", Long::class.java, id)
            val pending = jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ?", Long::class.java, id)
            if (receipt == 1L && pending == 0L) true else {
                Thread.sleep(25)
                false
            }
        }
        assertThat(delivered).isTrue()

        runBlocking {
            val result = ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class)
                .accept(TaxonObservationsEnrichmentCommand(id, listOf("MISSING-A")))
            assertThat(result.isRight()).isTrue()
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_observations_enrichment_request WHERE source_id = ?", Long::class.java, id))
            .isEqualTo(1L)
    }

    @Test
    fun `a rejected creation leaves neither a quiz nor a durable intent`() {
        val name = "PLANT-66 invalid fixture"
        val subject = "quiz-enrichment-invalid"
        val token = tokenFor(subject, roles = listOf("USER"))
        val intents = """
            SELECT quiz_id FROM (
                SELECT quiz_id FROM quiz_taxons_observations_enrichment_outbox UNION SELECT source_id FROM taxon_observations_enrichment_request
            ) durable ORDER BY quiz_id
        """.trimIndent()
        val before = jdbc.queryForList(intents, String::class.java)
        post("/api/v1/quizzes", mapOf(
            "name" to name,
            "visibility" to "PRIVATE",
            "species" to listOf(mapOf("taxonId" to "MISSING-A", "observationIds" to emptyList<Long>())),
        ), token).then().statusCode(400)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz WHERE name = ?", Long::class.java, name)).isEqualTo(0L)
        assertThat(jdbc.queryForList(intents, String::class.java)).isEqualTo(before)
    }
}
