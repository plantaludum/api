package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNull
import io.restassured.path.json.JsonPath
import io.restassured.RestAssured
import io.restassured.http.ContentType
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/**
 * `PUT` and `DELETE /api/v1/quizzes/{id}` end to end. Every test uses its own users and its own
 * quiz names, because the Testcontainers database is shared across test classes.
 */
class QuizEditDeleteTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private fun subject(name: String) = "edit-$name-0001"

    private fun user(name: String) = tokenFor("token-edit-$name", subject = subject(name), roles = listOf("USER"))

    private fun body(name: String, visibility: String = "GLOBAL", taxa: List<String> = (1..6).map { "$it" }): Map<String, Any> = mapOf(
        "name" to name,
        "visibility" to visibility,
        "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
    )

    private fun create(token: String, body: Map<String, Any>, language: String? = null): JsonPath =
        post("/api/v1/quizzes", body, token, language).then().statusCode(201).extract().jsonPath()

    private fun createId(token: String, body: Map<String, Any>): String = create(token, body).getString("id")

    private fun edit(id: String, body: Any, token: String?) = put("/api/v1/quizzes/$id", body, token)

    private fun remove(id: String, token: String?) = delete("/api/v1/quizzes/$id", token)

    private fun stored(id: String): Map<String, Any?> =
        jdbc.queryForMap("SELECT * FROM quiz WHERE id = ?", id) +
            ("species" to jdbc.queryForList("SELECT taxon_id FROM quiz_species WHERE quiz_id = ? ORDER BY id", String::class.java, id))

    private fun assertUnchanged(id: String, action: () -> Unit) {
        val before = stored(id)
        action()
        assertThat(stored(id)).isEqualTo(before)
    }

    /** Both endpoints answer [status] and [code], and the quiz stays as it was. */
    private fun assertBothRefused(id: String, token: String, status: Int, code: String) = assertUnchanged(id) {
        listOf(edit(id, body("Volé"), token), remove(id, token)).forEach {
            assertThat(it.then().statusCode(status).extract().jsonPath().getString("code")).isEqualTo(code)
        }
    }

    private fun searchIds(name: String, token: String? = null): List<String> =
        get("/api/v1/quizzes/search?size=100&name=$name", token).then().statusCode(200).extract().jsonPath().getList("items.id")

    private fun game(
        quizId: String,
        startedAt: Instant,
        plantCount: Int = 6,
        mistakenTaxonId: String? = null,
    ): Map<String, Any?> = mapOf(
        "id" to UUID.randomUUID().toString(),
        "quizId" to quizId,
        "status" to "COMPLETED",
        "settings" to mapOf("level" to "DISCOVERY", "plantCount" to plantCount, "photosPerQuestion" to 3, "names" to "BOTH", "timeLimitSeconds" to null),
        "questionCount" to plantCount * 2,
        "rightAnswerCount" to plantCount * 2 - listOfNotNull(mistakenTaxonId).size,
        "durationSeconds" to 60,
        "startedAt" to startedAt.toString(),
        "finishedAt" to startedAt.plusSeconds(60).toString(),
        "errors" to listOfNotNull(mistakenTaxonId).map { mapOf("correctTaxonId" to it, "reason" to "SKIPPED") },
    )

    private fun record(body: Map<String, Any?>, token: String) = post("/api/v1/quiz-games", body, token)

    // Edit

    @Test
    fun `a rename keeps the species in their order and moves the update time`() {
        val author = user("rename")
        val created = create(author, body("Avant"))
        val id = created.getString("id")

        val edited = edit(id, body("Après"), author).then().statusCode(200).extract().jsonPath()

        assertThat(edited.getString("name")).isEqualTo("Après")
        assertThat(edited.getList<String>("species.taxonId")).containsExactly("1", "2", "3", "4", "5", "6")
        assertThat(LocalDateTime.parse(edited.getString("updatedAt"))).isGreaterThan(LocalDateTime.parse(edited.getString("createdAt")))
        assertThat(edited.getMap<String, Any?>("").keys).isEqualTo(created.getMap<String, Any?>("").keys)
        assertThat(get("/api/v1/quizzes/$id", author).then().statusCode(200).extract().jsonPath().getString("name")).isEqualTo("Après")
    }

    @Test
    fun `the species are replaced by those sent, in the order sent`() {
        val author = user("species")
        val id = createId(author, body("Remplacement"))
        val sent = listOf("9", "3", "8", "1", "7")

        val edited = edit(id, body("Remplacement", taxa = sent), author).then().statusCode(200).extract().jsonPath()

        assertThat(edited.getList<String>("species.taxonId")).isEqualTo(sent)
        val detail = get("/api/v1/quizzes/$id/detail").then().statusCode(200).extract().jsonPath()
        assertThat(detail.getList<String>("species.taxonId")).isEqualTo(sent)
    }

    @Test
    fun `a public quiz made private disappears for the other users`() {
        val author = user("hide")
        val reader = user("hide-reader")
        val id = createId(author, body("Editcache"))
        assertThat(searchIds("editcache", reader)).containsExactly(id)

        edit(id, body("Editcache", visibility = "PRIVATE"), author).then().statusCode(200)

        val hidden = get("/api/v1/quizzes/$id/detail", reader).then().statusCode(404).extract().jsonPath()
        assertThat(hidden.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(searchIds("editcache", reader)).isEmpty()
        assertThat(searchIds("editcache", author)).containsExactly(id)
    }

    @Test
    fun `an edit ignores the language header and the body fields it does not know`() {
        val author = user("frozen")
        val created = create(author, body("Figé"), language = "fr")
        val id = created.getString("id")
        val extended = body("Figé 2") +
            mapOf("id" to "other", "author" to subject("other"), "type" to "EDITORIAL", "language" to "deu", "createdAt" to "2020-01-01T00:00:00")

        val edited = RestAssured.given().baseUri("http://localhost:$port")
            .header("Authorization", "Bearer $author").header("Accept-Language", "en")
            .contentType(ContentType.JSON).body(extended).put("/api/v1/quizzes/$id")
            .then().statusCode(200).extract().jsonPath()

        val kept = listOf("id", "author", "type", "language", "createdAt")
        val read = get("/api/v1/quizzes/$id", author).then().statusCode(200).extract().jsonPath()
        assertThat(read.getString("name")).isEqualTo("Figé 2")
        assertThat(read.getString("language")).isEqualTo("fra")
        kept.minus("createdAt").forEach { field ->
            assertThat(edited.getString(field), name = field).isEqualTo(created.getString(field))
            assertThat(read.getString(field), name = field).isEqualTo(created.getString(field))
        }
        // The database keeps microseconds, the answer to the creation may hold more digits.
        assertThat(edited.getString("createdAt").take(23)).isEqualTo(created.getString("createdAt").take(23))
    }

    @Test
    fun `an invalid edit answers 400 and leaves the quiz unchanged`() {
        val author = user("invalid")
        val id = createId(author, body("Valide", taxa = listOf("1", "2", "3", "4")))

        assertUnchanged(id) {
            val message = edit(id, body("Valide", taxa = listOf("1", "2", "3")), author)
                .then().statusCode(400).extract().jsonPath().getString("message")
            assertThat(message).contains("at least 4")
            assertThat(message).contains("got 3")
            edit(id, body(""), author).then().statusCode(400)
            edit(id, body("Valide", visibility = "NOPE"), author).then().statusCode(400)
            edit(id, body("Valide", taxa = (1..11).map { "$it" }), author).then().statusCode(400)
        }
    }

    @Test
    fun `an edit accepts a visibility of the creation contract`() {
        val author = user("unlisted")
        val id = createId(author, body("Non listé"))

        assertThat(edit(id, body("Non listé", visibility = "UNLISTED"), author).then().statusCode(200).extract().jsonPath().getString("visibility"))
            .isEqualTo("UNLISTED")
    }

    // Deletion

    @Test
    fun `a deleted quiz is unknown to everyone, its author included`() {
        val author = user("delete")
        val reader = user("delete-reader")
        val id = createId(author, body("Editsupprime"))
        fun feedIds() = get("/api/v1/feed?size=100", reader).then().statusCode(200).extract().jsonPath().getList<String>("items.quiz.id")
        assertThat(feedIds()).contains(id)

        assertThat(remove(id, author).then().statusCode(204).extract().asString()).isEqualTo("")

        assertThat(get("/api/v1/quizzes/$id/detail", author).then().statusCode(404).extract().jsonPath().getString("code"))
            .isEqualTo("QUIZ_NOT_FOUND")
        assertThat(remove(id, author).then().statusCode(404).extract().jsonPath().getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(edit(id, body("Retour"), author).then().statusCode(404).extract().jsonPath().getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(feedIds()).doesNotContain(id)
        assertThat(searchIds("editsupprime", reader)).isEmpty()
    }

    @Test
    fun `a deletion removes the likes and the progression, and keeps the games and the statistics`() {
        val author = user("records")
        val player = user("records-player")
        val deleted = createId(author, body("Joué"))
        val other = createId(author, body("Joué aussi"))
        post("/api/v1/quiz-likes", mapOf("quizId" to deleted), player).then().statusCode(201)
        val start = Instant.parse("2026-07-06T20:00:00Z")
        repeat(10) { record(game(other, start.minusSeconds(3600L + it)), player).then().statusCode(201) }
        record(game(deleted, start), player).then().statusCode(201)
        val last = game(deleted, start.plusSeconds(100), mistakenTaxonId = "2")
        record(last, player).then().statusCode(201)

        remove(deleted, author).then().statusCode(204)

        assertThat(get("/api/v1/quiz-likes", player).then().statusCode(200).extract().jsonPath().getList<Any>("")).isEmpty()
        val progression = get("/api/v1/quiz-progression", player).then().statusCode(200).extract().jsonPath()
        assertThat(progression.getList<String>("quizId")).containsExactly(other)
        val history = get("/api/v1/quiz-games", player).then().statusCode(200).extract().jsonPath()
        assertThat(history.getLong("totalElements")).isEqualTo(12L)
        assertThat(history.getString("items[0].id")).isEqualTo(last["id"])
        assertThat(history.getInt("items[0].rightAnswerCount")).isEqualTo(11)
        assertThat(history.getList<String>("items[0].errors.correctTaxonId")).containsExactly("2")
        assertThat(history.get<Any?>("items[0].quizName")).isNull()
        assertThat(history.get<Any?>("items[0].quizPhoto")).isNull()
        val statistics = get("/api/v1/quiz-statistics", player).then().statusCode(200).extract().jsonPath()
        assertThat(statistics.getInt("completedGameCount")).isEqualTo(12)
    }

    // Permissions

    @Test
    fun `a caller without a token gets 401 and a caller without the role 403, even on their own quiz`() {
        val id = createId(user("roles"), body("Rôles"))
        val withoutRole = tokenFor("token-edit-roles-none", subject = subject("roles"))

        assertUnchanged(id) {
            edit(id, body("Volé"), null).then().statusCode(401)
            remove(id, null).then().statusCode(401)
            edit(id, body("Volé"), withoutRole).then().statusCode(403)
            remove(id, withoutRole).then().statusCode(403)
        }
    }

    @Test
    fun `the private quiz of another author answers as an unknown id`() {
        val stranger = user("private-stranger")
        val id = createId(user("private-author"), body("Secret", visibility = "PRIVATE"))
        val unknown = UUID.randomUUID().toString()

        assertBothRefused(id, stranger, 404, "QUIZ_NOT_FOUND")
        listOf<(String) -> String>({ edit(it, body("Volé"), stranger).asString() }, { remove(it, stranger).asString() }).forEach { call ->
            assertThat(call(id).replace(id, "<id>")).isEqualTo(call(unknown).replace(unknown, "<id>"))
        }
    }

    @Test
    fun `the public quiz of another author is forbidden, before its body is validated`() {
        val stranger = user("public-stranger")
        val id = createId(user("public-author"), body("Public"))

        assertBothRefused(id, stranger, 403, "FORBIDDEN")
        assertUnchanged(id) { edit(id, body(""), stranger).then().statusCode(403) }
    }

    @Test
    fun `an official quiz is forbidden to everyone, its editor included`() {
        val editor = user("official-editor")
        val id = createId(editor, body("Officiel"))
        // The API cannot create an official quiz.
        jdbc.update("UPDATE quiz SET type = 'EDITORIAL' WHERE id = ?", id)

        assertBothRefused(id, user("official-reader"), 403, "FORBIDDEN")
        assertBothRefused(id, editor, 403, "FORBIDDEN")
    }

    @Test
    fun `friends that cannot be resolved answer 500 and leave the quiz unchanged`() {
        val stranger = user("friends-stranger")
        val id = createId(user("friends-author"), body("Amis", visibility = "FRIEND"))

        assertUnchanged(id) {
            jdbc.execute("ALTER TABLE user_friendship RENAME TO user_friendship_away")
            try {
                edit(id, body("Volé"), stranger).then().statusCode(500)
                remove(id, stranger).then().statusCode(500)
            } finally {
                jdbc.execute("ALTER TABLE user_friendship_away RENAME TO user_friendship")
            }
        }
    }

    // Games started before an edit

    @Test
    fun `a game started before its species were edited is recorded with its mistake on a removed species`() {
        val author = user("game")
        val player = user("game-player")
        val id = createId(author, body("Modifié pendant la partie"))
        val beforeEdit = Instant.now().minusSeconds(60)
        edit(id, body("Modifié pendant la partie", taxa = listOf("1", "2", "3", "4", "5")), author).then().statusCode(200)

        record(game(id, beforeEdit, mistakenTaxonId = "6"), player).then().statusCode(201)

        val history = get("/api/v1/quiz-games", player).then().statusCode(200).extract().jsonPath()
        assertThat(history.getList<String>("items[0].errors.correctTaxonId")).containsExactly("6")

        val late = record(game(id, Instant.now().plusSeconds(1), plantCount = 5, mistakenTaxonId = "6"), player)
        assertThat(late.then().statusCode(400).extract().jsonPath().getString("code")).isEqualTo("UNKNOWN_QUIZ_SPECIES")
    }
}
