package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.UUID

/**
 * Single-quiz reads end to end: `GET /api/v1/quizzes/{id}` stays authenticated and answers 404 for
 * a quiz the caller may not read, with the same body as an unknown id. Every test uses its own
 * users, because the Testcontainers database is shared across the class.
 */
class QuizDetailTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private fun user(name: String) = tokenFor("token-detail-$name", subject = subject(name), roles = listOf("USER"))

    private fun subject(name: String) = "detail-$name-0001"

    private fun createQuiz(token: String, name: String, visibility: String = "GLOBAL", taxa: List<Long> = listOf(1, 2, 3, 4)): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to visibility,
                "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    /** The API cannot create a system-generated quiz, so the test writes one directly. */
    private fun createSystemQuiz(recipient: String): String {
        val id = UUID.randomUUID().toString()
        val now = Timestamp.valueOf(LocalDateTime.now())
        jdbcTemplate.update(
            "insert into quiz (id, name, type, visibility, author, assigned_to, created_at, updated_at) " +
                "values (?, 'Detail system quiz', 'SYSTEM_GENERATED', 'PRIVATE', null, ?, ?, ?)",
            id, recipient, now, now,
        )
        (1L..4L).forEach { taxonId ->
            jdbcTemplate.update("insert into quiz_species (quiz_id, taxon_id) values (?, ?)", id, taxonId)
        }
        return id
    }

    private fun befriend(requester: String, requesterToken: String, target: String, targetToken: String) {
        val requestId = post("/api/v1/friend-requests", mapOf("targetUserId" to subject(target)), requesterToken)
            .then().statusCode(201).extract().jsonPath().getString("id")
        post("/api/v1/friend-requests/$requestId/response", mapOf("accept" to true), targetToken).then().statusCode(200)
    }

    private val unknownId = "00000000-0000-0000-0000-000000000000"

    @Test
    fun `get by id still requires a token`() {
        val quizId = createQuiz(user("anon-author"), "Detail get anonymous")
        get("/api/v1/quizzes/$quizId").then().statusCode(401)
    }

    @Test
    fun `get by id keeps its 200 shape for a readable quiz`() {
        val author = user("shape-author")
        val quizId = createQuiz(author, "Detail get shape")

        val res = get("/api/v1/quizzes/$quizId", user("shape-reader")).then().statusCode(200).extract().jsonPath()
        assertThat(res.getString("id")).isEqualTo(quizId)
        assertThat(res.getString("author")).isEqualTo(subject("shape-author"))
        assertThat(res.getList<Any>("species").size).isEqualTo(4)
    }

    @Test
    fun `get by id answers 404 with the unknown-id body for an unreadable quiz`() {
        val author = user("hidden-author")
        val stranger = user("hidden-stranger")
        val unknown = get("/api/v1/quizzes/$unknownId", stranger).then().statusCode(404).extract().jsonPath()

        listOf("PRIVATE", "UNLISTED", "FRIEND").forEach { visibility ->
            val quizId = createQuiz(author, "Detail get $visibility", visibility = visibility)
            val hidden = get("/api/v1/quizzes/$quizId", stranger).then().statusCode(404).extract().jsonPath()
            assertThat(hidden.getString("code")).isEqualTo(unknown.getString("code"))
            assertThat(hidden.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        }
        get("/api/v1/quizzes/${createSystemQuiz(subject("hidden-author"))}", stranger).then().statusCode(404)
    }

    @Test
    fun `get by id lets the author, an accepted friend and the recipient read`() {
        val authorToken = user("reader-author")
        val friendToken = user("reader-friend")
        val privateId = createQuiz(authorToken, "Detail get own private", visibility = "PRIVATE")
        val friendId = createQuiz(authorToken, "Detail get friend", visibility = "FRIEND")

        get("/api/v1/quizzes/$privateId", authorToken).then().statusCode(200)
        get("/api/v1/quizzes/$friendId", friendToken).then().statusCode(404)
        befriend("reader-author", authorToken, "reader-friend", friendToken)
        get("/api/v1/quizzes/$friendId", friendToken).then().statusCode(200)

        val recipient = user("reader-recipient")
        get("/api/v1/quizzes/${createSystemQuiz(subject("reader-recipient"))}", recipient).then().statusCode(200)
    }
}
