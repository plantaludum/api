package org.plantaludum.base.web.integration.feedback

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The whole path with the forwarding on: a local HTTP server stands for Linear. The context is
 * closed after the class and the class runs late, so that its forwarding never takes the stored
 * feedbacks another class is still checking: every class shares one database.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Order(Int.MAX_VALUE - 2)
class FeedbackForwardingIntegrationTest : BaseWebTest() {

    companion object {
        private val mapper = ObjectMapper()
        private val issues = CopyOnWriteArrayList<JsonNode>()
        private val tokenRequests = AtomicInteger()

        /** Titles whose next creation answers 503, once. */
        private val failingOnce = CopyOnWriteArrayList<String>()

        private val linear: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/oauth/token") { exchange ->
                tokenRequests.incrementAndGet()
                exchange.answer(200, """{"access_token":"tok-test","token_type":"Bearer","expires_in":2591999}""")
            }
            createContext("/graphql") { exchange ->
                val input = mapper.readTree(exchange.requestBody.readAllBytes()).path("variables").path("input")
                when {
                    exchange.requestHeaders.getFirst("Authorization") != "Bearer tok-test" -> exchange.answer(401, "{}")
                    failingOnce.remove(input.path("title").asText()) -> exchange.answer(503, "unavailable")
                    else -> {
                        issues.add(input)
                        exchange.answer(200, """{"data":{"issueCreate":{"success":true,"issue":{"identifier":"TEST-${issues.size}"}}}}""")
                    }
                }
            }
            start()
        }

        private fun HttpExchange.answer(status: Int, body: String) {
            val bytes = body.toByteArray()
            responseHeaders.add("Content-Type", "application/json")
            sendResponseHeaders(status, bytes.size.toLong())
            responseBody.use { it.write(bytes) }
        }

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            val prefix = "plantaludum.feedback.linear"
            registry.add("$prefix.base-url") { "http://127.0.0.1:${linear.address.port}" }
            registry.add("$prefix.client-id") { "client-test" }
            registry.add("$prefix.client-secret") { "secret-test" }
            registry.add("$prefix.team-id") { "team-test" }
            registry.add("$prefix.project-id") { "project-feedbacks" }
            registry.add("$prefix.triage-state-id") { "state-triage" }
            registry.add("$prefix.label-ids.improvement") { "label-improvement" }
            registry.add("$prefix.label-ids.idea") { "label-idea" }
            registry.add("$prefix.label-ids.bug") { "label-bug" }
            registry.add("$prefix.label-ids.other") { "label-other" }
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var context: ApplicationContext

    private fun issuesTitled(title: String): List<JsonNode> = issues.filter { it.path("title").asText() == title }

    private fun waitUntil(seconds: Int, condition: () -> Boolean): Boolean =
        (1..seconds * 20).any { condition() || run { Thread.sleep(50); false } }

    @Test
    fun `a posted bug becomes one issue with the project, the Triage state and the bug label, and its row is erased`() {
        val message = "The forwarded bug of the integration test."

        postFeedback(port, feedbackBody(message, "type" to "bug")).then().statusCode(202)

        assertThat(context.containsBean("feedbackForwardingScheduler")).isTrue()
        // The scheduler polls every 5 seconds when it found nothing at its last pass.
        assertThat(waitUntil(20) { issuesTitled("Bug: $message").isNotEmpty() }).isTrue()
        val issue = issuesTitled("Bug: $message").single()
        assertThat(issue.path("teamId").asText()).isEqualTo("team-test")
        assertThat(issue.path("projectId").asText()).isEqualTo("project-feedbacks")
        assertThat(issue.path("stateId").asText()).isEqualTo("state-triage")
        assertThat(issue.path("labelIds").map { it.asText() }).isEqualTo(listOf("label-bug"))
        assertThat(issue.path("description").asText()).contains(message)
        assertThat(issue.path("description").asText()).contains("- Platform: Android 16")

        assertThat(waitUntil(5) { jdbc.queryForList("SELECT 1 FROM feedback WHERE message = ?", message).isEmpty() }).isTrue()
        val row = jdbc.queryForList("SELECT * FROM feedback WHERE tracker_issue_id LIKE 'TEST-%' AND type = 'bug' ORDER BY forwarded_at DESC").first()
        assertThat(row["status"]).isEqualTo("forwarded")
        assertThat(row["message"]).isNull()
        assertThat(row["device_model"]).isNull()
        assertThat(row["forwarded_at"]).isNotNull()
        assertThat(tokenRequests.get()).isEqualTo(1)
    }

    @Test
    fun `a Linear that answers 503 then 200 ends with the issue created`() {
        val message = "The idea forwarded at the second try."
        val title = "Idea: $message"
        failingOnce += title

        postFeedback(port, feedbackBody(message, "type" to "idea")).then().statusCode(202)

        assertThat(waitUntil(20) { jdbc.queryForList("SELECT 1 FROM feedback WHERE message = ? AND attempts = 1", message).isNotEmpty() }).isTrue()
        assertThat(issuesTitled(title)).hasSize(0)
        // The first delay is 30 seconds. The row is made due at once to keep the test short: the
        // delay itself is covered by the test of the store.
        jdbc.update("UPDATE feedback SET next_attempt_at = clock_timestamp() WHERE message = ?", message)

        assertThat(waitUntil(20) { issuesTitled(title).isNotEmpty() }).isTrue()
        assertThat(issuesTitled(title)).hasSize(1)
        assertThat(waitUntil(5) { jdbc.queryForList("SELECT 1 FROM feedback WHERE message = ?", message).isEmpty() }).isTrue()
    }
}
