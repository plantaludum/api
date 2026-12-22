package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limit of `GET /api/v1/observations/random-images`. The limit is written here, equal to
 * the default, so that this class gets its own application context and its own buckets: every
 * test client shares the address 127.0.0.1.
 */
class RandomImagesRateLimitTest : BaseWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.random-images.requests") { "30" }
        }
    }

    @Test
    fun `the 31st request within a minute answers 429 with Retry-After, for every caller, and the feed still answers`() {
        repeat(30) { get("/api/v1/observations/random-images?limit=1").then().statusCode(200) }

        val refused = get("/api/v1/observations/random-images?limit=1").then().statusCode(429).extract()
        val token = tokenFor("token-rate-limit", roles = listOf("USER"))

        assertThat(refused.header("Retry-After").toLong() in 1..60).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        get("/api/v1/observations/random-images?limit=1", token).then().statusCode(429)
        get("/api/v1/feed").then().statusCode(200)
        get("/api/v1/observations/random-images?limit=0").then().statusCode(429)
    }
}
