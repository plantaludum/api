package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limit of `GET /api/v1/observations/photo-sources`. The limit is written here, equal to
 * the default, with a tag of its own, so that this class gets its own application context and its
 * own buckets: every test client shares the address 127.0.0.1.
 */
class PhotoSourcesRateLimitTest : BaseWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.photo-sources.requests") { "30" }
            registry.add("plantaludum.rate-limit.photo-sources.period") { "PT1M" }
        }
    }

    @Test
    fun `the 31st request within a minute answers 429 with Retry-After, for every caller, and the random photos still answer`() {
        repeat(30) { get("/api/v1/observations/photo-sources?size=1").then().statusCode(200) }

        val refused = get("/api/v1/observations/photo-sources?size=1").then().statusCode(429).extract()
        val token = tokenFor("token-photo-sources-rate-limit", roles = listOf("USER"))

        assertThat(refused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(refused.jsonPath().getString("message").startsWith("Too many requests for photo sources")).isTrue()
        get("/api/v1/observations/photo-sources", token).then().statusCode(429)
        get("/api/v1/observations/random-images?limit=1").then().statusCode(200)
        get("/api/v1/feed").then().statusCode(200)
    }
}
