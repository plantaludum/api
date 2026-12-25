package org.plantaludum.base.web.integration.feedback

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The rate limit of `POST /api/v1/feedback`. The shipped limit is written here because the test
 * configuration raises it for the other classes, which also gives this class its own application
 * context and its own buckets: every test client shares the address 127.0.0.1.
 */
class FeedbackRateLimitTest : BaseWebTest() {

    companion object {
        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("plantaludum.rate-limit.feedback.requests") { "5" }
            registry.add("plantaludum.rate-limit.feedback.period") { "PT1H" }
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate

    private fun rows(message: String): List<Map<String, Any?>> =
        jdbc.queryForList("SELECT * FROM feedback WHERE message = ?", message)

    @Test
    fun `the 6th request of an account or of an address answers 429, a refused content counts, and nothing else is limited`() {
        val first = tokenFor("token-feedback-limit-1", subject = "feedback-limit-subject-1", roles = listOf("USER"))
        val second = tokenFor("token-feedback-limit-2", subject = "feedback-limit-subject-2")

        // One account: four accepted requests and one refused for its content use the five.
        repeat(4) { postFeedback(port, feedbackBody("Feedback $it of the first account."), first).then().statusCode(202) }
        postFeedback(port, feedbackBody("short"), first).then().statusCode(400)
        val refused = postFeedback(port, feedbackBody("Sixth feedback of the first account."), first).then().statusCode(429).extract()

        assertThat(refused.header("Retry-After").toLong() in 1..3600).isTrue()
        assertThat(refused.jsonPath().getString("code")).isEqualTo("TOO_MANY_REQUESTS")
        assertThat(rows("Sixth feedback of the first account.")).isEmpty()

        // Another account behind the same address has its own allowance, and so has the address.
        postFeedback(port, feedbackBody("Feedback of the second account."), second).then().statusCode(202)
        repeat(5) { postFeedback(port, feedbackBody("Anonymous feedback number $it.")).then().statusCode(202) }
        val anonymous = postFeedback(port, feedbackBody("Sixth anonymous feedback.")).then().statusCode(429).extract()

        assertThat(anonymous.header("Retry-After").toLong() in 1..3600).isTrue()
        assertThat(rows("Sixth anonymous feedback.")).isEmpty()
        postFeedback(port, feedbackBody("Second feedback of the second account."), second).then().statusCode(202)

        // A caller over the limit still reaches the other routes.
        get("/api/v1/feed").then().statusCode(200)
        get("/api/v1/feed", first).then().statusCode(200)
    }
}
