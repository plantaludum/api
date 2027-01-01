package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limit of `GET /api/v1/observations/taxa/{taxonId}/photos`. The limit is written here so
 * that this class gets its own application context and its own buckets: every test client shares
 * the address 127.0.0.1, and the shared test configuration lifts the limit.
 *
 * The 60 requests are the shipped number, the period is not. A bucket gives its requests back
 * one by one over the period: with one minute, a request comes back every second, and a test
 * that takes longer sees a 61st request accepted. With one hour, none comes back during the
 * test. `ApplicationYamlTest` checks the shipped period.
 */
class TaxonPhotosRateLimitTest : BaseWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.taxon-photos.requests") { "60" }
            registry.add("plantaludum.rate-limit.taxon-photos.period") { "PT1H" }
        }
    }

    private fun photos(taxonId: String, token: String? = null, query: String = "") =
        get("/api/v1/observations/taxa/$taxonId/photos$query", token)

    // One method: the limit is consumed for the whole class, so a second test would start over it.
    @Test
    fun `the 61st read of photos is refused with 429 and Retry-After, for every caller, and nothing else is refused`() {
        val token = tokenFor("token-taxon-photos-rate-limit", subject = "taxon-photos-rate-0001", roles = listOf("USER"))
        val expired = expiredTokenFor("token-taxon-photos-rate-limit-expired")
        val quizId = post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Photos rate limit quiz",
                "visibility" to "GLOBAL",
                "species" to listOf(1, 2, 3, 4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

        // Requests of every outcome and of several taxa share the 60 of the photos read.
        repeat(57) { photos("PHRL-${it % 5}").then().statusCode(200) }
        photos("PHRL-0", token).then().statusCode(200)
        photos("PHRL-1", query = "?size=500&page=2").then().statusCode(200)
        photos("PHRL-2", expired).then().statusCode(401)

        val refused = photos("PHRL-9").then().statusCode(429).extract()
        assertThat(refused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(refused.jsonPath().getString("message").startsWith("Too many requests for taxon photos")).isTrue()
        photos("PHRL-0", token).then().statusCode(429)

        get("/api/v1/quizzes/$quizId/detail").then().statusCode(200)
        get("/api/v1/observations/random-images?limit=1").then().statusCode(200)
        get("/api/v1/feed").then().statusCode(200)
    }
}
