package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isNull
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

/**
 * Pins the quiz creation contract (`POST /api/v1/quizzes`) and the "my quizzes" search the
 * future "Created" profile tab relies on. Every test uses its own users, because the
 * Testcontainers database is shared across test classes.
 */
class QuizCreateTest : BaseWebTest() {

    private fun user(name: String) = tokenFor("token-create-$name", subject = "create-$name-0001", roles = listOf("USER"))

    private fun body(name: String, visibility: String, taxonIds: List<Long>) = mapOf(
        "name" to name,
        "visibility" to visibility,
        "species" to taxonIds.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
    )

    private fun create(token: String, name: String, visibility: String): String =
        post("/api/v1/quizzes", body(name, visibility, listOf(1L, 2L, 3L, 4L)), token)
            .then().statusCode(201).extract().jsonPath().getString("id")

    @Test
    fun `a valid payload creates a user-registered quiz owned by the token subject`() {
        val token = user("valid")
        // These taxon ids are absent from the taxon table: creation does not check that taxa exist.
        val taxonIds = listOf(900_004L, 900_001L, 900_003L, 900_002L)

        val res = post("/api/v1/quizzes", body("Fleurs de ma cour", "PRIVATE", taxonIds), token)
            .then().statusCode(201).extract()
        val json = res.jsonPath()

        assertThat(json.getString("name")).isEqualTo("Fleurs de ma cour")
        assertThat(json.getString("type")).isEqualTo("USER_REGISTERED")
        assertThat(json.getString("visibility")).isEqualTo("PRIVATE")
        assertThat(json.getString("author")).isEqualTo("create-valid-0001")
        assertThat(json.getString("assignedTo")).isNull()
        assertThat(json.getList<Number>("species.taxonId").map { it.toLong() }).containsExactly(*taxonIds.toTypedArray())
        assertThat(json.getString("createdAt")).isEqualTo(json.getString("updatedAt"))
    }

    @Test
    fun `unknown body fields are ignored and cannot set the author`() {
        val token = user("unknown-field")
        val payload = body("Champ inconnu", "GLOBAL", listOf(1L, 2L, 3L, 4L)) + ("author" to "someone-else")

        val res = post("/api/v1/quizzes", payload, token).then().statusCode(201).extract()

        assertThat(res.jsonPath().getString("author")).isEqualTo("create-unknown-field-0001")
    }

    @Test
    fun `an empty name is rejected with 400`() {
        // CreateQuizUseCaseTest has no empty-name case, so this is the only proof of the rule.
        post("/api/v1/quizzes", body("", "GLOBAL", listOf(1L, 2L, 3L, 4L)), user("empty-name"))
            .then().statusCode(400)
    }

    @Test
    fun `fewer than four species are rejected with 400`() {
        val res = post("/api/v1/quizzes", body("Trois espèces", "GLOBAL", listOf(1L, 2L, 3L)), user("three-species"))
            .then().statusCode(400).extract()

        assertThat(res.jsonPath().getString("message")).contains("at least 4 species")
    }

    @Test
    fun `ten species are accepted and the quiz reads back`() {
        val token = user("ten-species")
        val taxonIds = (1L..10L).toList()

        val id = post("/api/v1/quizzes", body("Dix espèces", "PRIVATE", taxonIds), token)
            .then().statusCode(201).extract().jsonPath().getString("id")

        // A read goes through the same domain factory as a creation, so it is capped too.
        val read = get("/api/v1/quizzes/$id", token).then().statusCode(200).extract().jsonPath()
        assertThat(read.getList<Number>("species.taxonId").map { it.toLong() }).containsExactly(*taxonIds.toTypedArray())
    }

    @Test
    fun `more than ten species are rejected with 400`() {
        val res = post("/api/v1/quizzes", body("Onze espèces", "GLOBAL", (1L..11L).toList()), user("eleven-species"))
            .then().statusCode(400).extract()

        assertThat(res.jsonPath().getString("message")).contains("at most 10 species")
    }

    @Test
    fun `an unknown visibility is rejected with 400`() {
        post("/api/v1/quizzes", body("Visibilité inconnue", "NOPE", listOf(1L, 2L, 3L, 4L)), user("bad-visibility"))
            .then().statusCode(400)
    }

    @Test
    fun `a payload with several errors is rejected with a single 400`() {
        post("/api/v1/quizzes", body("", "NOPE", listOf(1L, 2L, 3L)), user("many-errors"))
            .then().statusCode(400)
    }

    @Test
    fun `an anonymous caller gets 401`() {
        post("/api/v1/quizzes", body("Anonyme", "GLOBAL", listOf(1L, 2L, 3L, 4L)))
            .then().statusCode(401)
    }

    @Test
    fun `a token without the USER role gets 403`() {
        val noRole = tokenFor("token-create-norole", subject = "create-norole-0001", roles = emptyList())

        post("/api/v1/quizzes", body("Sans rôle", "GLOBAL", listOf(1L, 2L, 3L, 4L)), noRole)
            .then().statusCode(403)
    }

    @Test
    fun `the author search returns every quiz of the caller and only the public ones to others`() {
        val author = user("mine-author")
        val stranger = user("mine-stranger")
        val globalId = create(author, "Mes quiz public", "GLOBAL")
        val privateId = create(author, "Mes quiz privé", "PRIVATE")
        val path = "/api/v1/quizzes/search?author=create-mine-author-0001&size=50"

        fun ids(token: String?): List<String> =
            get(path, token).then().statusCode(200).extract().jsonPath().getList("items.id")

        assertThat(ids(author)).containsExactlyInAnyOrder(globalId, privateId)
        assertThat(ids(stranger)).containsExactly(globalId)
        assertThat(ids(null)).containsExactly(globalId)
    }
}
