package org.plantaludum.base.web.integration.feedback

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate

/** Runs without Linear properties, as every test context does: feedbacks are stored and wait. */
class FeedbackEndpointTest : BaseWebTest() {

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var context: ApplicationContext

    private fun rows(message: String): List<Map<String, Any?>> =
        jdbc.queryForList("SELECT * FROM feedback WHERE message = ?", message)

    private fun count(): Long = jdbc.queryForObject("SELECT count(*) FROM feedback", Long::class.java)!!

    @Test
    fun `an anonymous caller gets 202 without a body, and one row is stored as pending`() {
        val message = "Anonymous feedback, stored once.  "

        val response = postFeedback(port, feedbackBody(message)).then().statusCode(202).extract()

        assertThat(response.body().asString()).isEmpty()
        val row = rows(message.trim()).single()
        assertThat(row["status"]).isEqualTo("pending")
        assertThat(row["type"]).isEqualTo("bug")
        assertThat(row["contact_email"]).isNull()
        assertThat(row["platform"]).isEqualTo("android")
        assertThat(row["device_model"]).isEqualTo("Google Pixel 9")
        assertThat(row["environment"]).isEqualTo("dev")
        assertThat(row["attempts"]).isEqualTo(0)
    }

    @Test
    fun `a caller with a token and no role gets 202 and one stored row`() {
        val message = "Feedback of an account without a role."
        val token = tokenFor("token-feedback-no-role", subject = "feedback-no-role-subject", roles = emptyList())

        postFeedback(port, feedbackBody(message), token).then().statusCode(202)

        assertThat(rows(message).size).isEqualTo(1)
    }

    @Test
    fun `a token the decoder refuses gets 401 and no row`() {
        val message = "Feedback sent with a refused token."

        postFeedback(port, feedbackBody(message), "token-feedback-unknown").then().statusCode(401)

        assertThat(rows(message)).isEmpty()
    }

    @Test
    fun `an invalid content gets 400 and no row`() {
        val before = count()
        val valid = feedbackBody("A feedback that would be valid.")
        val invalid: List<Any?> = listOf(
            valid + ("type" to "praise"),
            valid + ("message" to "m".repeat(2001)),
            valid + ("message" to "12345678" + " ".repeat(10)),
            valid - "appVersion",
            valid - "contactAllowed",
            valid + ("contactAllowed" to "true"),
            valid + ("contactAllowed" to 1),
            valid + ("contactAllowed" to null),
            valid + ("platform" to "windows"),
            valid + ("environment" to "staging"),
            valid + ("deviceModel" to "m".repeat(101)),
            valid + ("message" to 1234567890123),
            null,
            "{\"type\": ",
            "[]",
            "{}",
        )

        invalid.forEach { body ->
            assertThat(postFeedback(port, body).statusCode, "body: $body").isEqualTo(400)
        }

        assertThat(count()).isEqualTo(before)
    }

    @Test
    fun `every refused field is named in one answer, without its value`() {
        val body = feedbackBody("short", "type" to "praise-value", "platform" to "windows-value")

        val message = postFeedback(port, body).then().statusCode(400).extract().jsonPath().getString("message")

        listOf("`type`", "`message`", "`platform`").forEach { assertThat(message).contains(it) }
        listOf("praise-value", "windows-value", "short").forEach { assertThat(message).doesNotContain(it) }
    }

    @Test
    fun `an account that agrees to be contacted is stored with the email of its token and without its id`() {
        val message = "Feedback of an account that can be contacted."
        val subject = "feedback-contact-subject-1"
        val token = tokenFor("token-feedback-contact", subject = subject, username = "ada", roles = listOf("USER"))

        postFeedback(port, feedbackBody(message, "contactAllowed" to true), token).then().statusCode(202)

        val row = rows(message).single()
        assertThat(row["contact_email"]).isEqualTo("$subject@plantaludum.local")
        // The email of a test token is built from its subject, so the subject is looked for in
        // every other column.
        (row - "contact_email").values.forEach { assertThat(it.toString()).doesNotContain(subject) }
        row.values.forEach { assertThat(it.toString()).doesNotContain("ada") }
    }

    @Test
    fun `an account that does not agree is stored without any identity`() {
        val message = "Feedback of an account that stays unknown."
        val subject = "feedback-private-subject-1"
        val token = tokenFor("token-feedback-private", subject = subject, roles = listOf("USER"))

        postFeedback(port, feedbackBody(message, "contactAllowed" to false), token).then().statusCode(202)

        val row = rows(message).single()
        assertThat(row["contact_email"]).isNull()
        row.values.forEach { assertThat(it.toString()).doesNotContain(subject) }
    }

    @Test
    fun `an anonymous caller that agrees to be contacted gets 202 without any identity`() {
        val message = "Anonymous feedback asking for an answer."

        postFeedback(port, feedbackBody(message, "contactAllowed" to true)).then().statusCode(202)

        assertThat(rows(message).single()["contact_email"]).isNull()
    }

    @Test
    fun `without Linear properties no forwarding exists and the stored feedback waits`() {
        val message = "Feedback that waits for the forwarding."

        postFeedback(port, feedbackBody(message)).then().statusCode(202)

        assertThat(context.containsBean("feedbackForwardingScheduler")).isFalse()
        val row = rows(message).single()
        assertThat(row["status"]).isEqualTo("pending")
        assertThat(row["lease_token"]).isNull()
    }
}
