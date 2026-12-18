package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate

/** With the workers off (the default), creation keeps its usual contract and the intent waits durably. */
class QuizTaxonsObservationsEnrichmentWorkersOffTest : BaseWebTest() {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Test
    fun `creation answers 201 and the intent stays pending without any delivery or lease`() {
        val token = tokenFor("workers-off", roles = listOf("USER"))
        val species = listOf("OFF-A", "OFF-B", "OFF-C", "OFF-D").map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) }
        val id = post("/api/v1/quizzes", mapOf("name" to "Workers off", "visibility" to "PRIVATE", "species" to species), token)
            .then().statusCode(201).extract().jsonPath().getString("id")
        Thread.sleep(2_500)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = ? AND lease_token IS NULL AND attempts = 0", Long::class.java, id))
            .isEqualTo(1L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_observations_enrichment_request WHERE source_id = ?", Long::class.java, id)).isEqualTo(0L)
    }

    @Test
    fun `a preview and a quiz read create no intent`() {
        val before = jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox", Long::class.java)
        get("/api/v1/quizzes/search?size=5").then().statusCode(200)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox", Long::class.java)).isEqualTo(before)
    }
}
