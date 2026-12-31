package org.plantaludum.base.web.integration.speciesdescription

import io.restassured.RestAssured
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limits of `GET /api/v1/taxons/{id}/description` and `GET /api/v1/description-schema`.
 * The limits are written here, equal to the defaults, so that this class gets its own application
 * context and its own buckets: every test client shares the address 127.0.0.1, and the shared
 * test configuration lifts both limits.
 */
class DescriptionRateLimitTest : DescriptionWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.taxon-description.requests") { "60" }
            registry.add("plantaludum.rate-limit.taxon-description.period") { "PT1M" }
            registry.add("plantaludum.rate-limit.description-schema.requests") { "10" }
            registry.add("plantaludum.rate-limit.description-schema.period") { "PT1M" }
        }
    }

    private val schemaPath = "/api/v1/description-schema"

    private fun description(id: String, query: String = "") = get("/api/v1/taxons/$id/description$query")

    // One method: both limits are consumed for the whole class, so a second test would start
    // over them.
    @Test
    fun `each route refuses its requests over the limit with 429 and Retry-After, for every caller, and nothing else is refused`() {
        loadSchema()
        importDescriptions()
        val token = tokenFor("token-description-rate-limit", roles = listOf("USER"))

        val tag = get(schemaPath).then().statusCode(200).extract().header("ETag")
        repeat(8) { get(schemaPath).then().statusCode(200) }
        get(schemaPath, null, mapOf("If-None-Match" to tag)).then().statusCode(304)

        val schemaRefused = get(schemaPath).then().statusCode(429).extract()
        assertThat(schemaRefused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(schemaRefused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(schemaRefused.jsonPath().getString("message").startsWith("Too many requests for the description schema")).isTrue()
        get(schemaPath, null, mapOf("If-None-Match" to tag)).then().statusCode(429)
        get(schemaPath, token).then().statusCode(429)

        // Requests of every outcome and of several taxa share the 60 of the descriptions.
        repeat(55) { description(species).then().statusCode(200) }
        description(family).then().statusCode(200)
        description(undescribed).then().statusCode(200)
        description("949999").then().statusCode(404)
        description(species, "?verification=maybe").then().statusCode(400)
        encodedDescription().then().statusCode(200)

        val refused = description(family).then().statusCode(429).extract()
        assertThat(refused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(refused.jsonPath().getString("message").startsWith("Too many requests for species descriptions")).isTrue()
        get("/api/v1/taxons/$species/description", token).then().statusCode(429)
        encodedDescription().then().statusCode(429)

        get("/api/v1/observations/random-images?limit=1").then().statusCode(200)
        get("/api/v1/feed").then().statusCode(200)
    }

    /** The description route written with a percent-encoded letter, sent as it is. */
    private fun encodedDescription() =
        RestAssured.given().baseUri("http://localhost:$port").urlEncodingEnabled(false)
            .get("/api/v1/taxons/$species/descriptio%6E")
}
