package org.plantaludum.base.web.integration.taxon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limit of `GET /api/v1/taxons/{id}/vernacular-names`. The limit is written here so that
 * this class gets its own application context and its own buckets: every test client shares the
 * address 127.0.0.1, and the shared test configuration lifts the limit.
 *
 * The 60 requests are the shipped number, the period is not. A bucket gives its requests back
 * one by one over the period: with one minute, a request comes back every second, and a test
 * that takes longer sees a 61st request accepted. With one hour, none comes back during the
 * test. `ApplicationYamlTest` checks the shipped period.
 */
class TaxonVernacularNamesRateLimitTest : BaseWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.taxon-vernacular-names.requests") { "60" }
            registry.add("plantaludum.rate-limit.taxon-vernacular-names.period") { "PT1H" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun insertTaxon(id: String, canonical: String) {
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values (:id, :full, :canonical, 'species', 'accepted') on conflict (id) do nothing",
        ).param("id", id).param("full", "$canonical L.").param("canonical", canonical).update()
    }

    private fun names(id: String, token: String? = null) = get("/api/v1/taxons/$id/vernacular-names", token)

    // One method: the limit is consumed for the whole class, so a second test would start over it.
    @Test
    fun `the 61st read of vernacular names is refused with 429 and Retry-After, for every caller, and nothing else is refused`() {
        insertTaxon("970001", "Tvnlimit alpha")
        insertTaxon("970002", "Tvnlimit beta")
        val token = tokenFor("token-taxon-names-rate-limit", roles = listOf("USER"))

        // Requests of every outcome and of several taxa share the 60 of the vernacular names.
        repeat(56) { names("970001").then().statusCode(200) }
        names("970002").then().statusCode(200)
        names("970002", token).then().statusCode(200)
        names("979999").then().statusCode(404)
        names("not_an_id").then().statusCode(404)

        val refused = names("970002").then().statusCode(429).extract()
        assertThat(refused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(refused.jsonPath().getString("message").startsWith("Too many requests for vernacular names")).isTrue()
        names("970001", token).then().statusCode(429)

        get("/api/v1/taxons/970001").then().statusCode(200)
        get("/api/v1/taxons/970001/description").then().statusCode(200)
        get("/api/v1/feed").then().statusCode(200)
    }
}
