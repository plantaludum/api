package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

/**
 * Like endpoints end to end: authentication, the 201/409/204/404 toggle contract and the rule
 * that only a quiz visible to the caller can be liked. Every test uses its own users, because the
 * Testcontainers database is shared across the class.
 */
class QuizLikeTest : BaseWebTest() {

    private fun user(name: String) = tokenFor("token-like-$name", subject = "like-$name-0001", roles = listOf("USER"))

    private fun createQuiz(token: String, name: String, visibility: String = "GLOBAL"): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to visibility,
                "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    private fun like(quizId: String, token: String?) = post("/api/v1/quiz-likes", mapOf("quizId" to quizId), token)

    private fun likedQuizIds(token: String): List<String> =
        get("/api/v1/quiz-likes", token).then().statusCode(200).extract().jsonPath().getList("quizId")

    @Test
    fun `anonymous callers get 401 on the three like endpoints`() {
        like("any-quiz-id", null).then().statusCode(401)
        delete("/api/v1/quiz-likes/any-quiz-id").then().statusCode(401)
        get("/api/v1/quiz-likes").then().statusCode(401)
    }

    @Test
    fun `like, like again, list, unlike, unlike again`() {
        val author = user("toggle-author")
        val fan = user("toggle-fan")
        val quizId = createQuiz(author, "Like toggle quiz")

        like(quizId, fan).then().statusCode(201)
        like(quizId, fan).then().statusCode(409)
        assertThat(likedQuizIds(fan)).containsExactly(quizId)
        delete("/api/v1/quiz-likes/$quizId", fan).then().statusCode(204)
        delete("/api/v1/quiz-likes/$quizId", fan).then().statusCode(404)
        assertThat(likedQuizIds(fan)).isEqualTo(emptyList<String>())
    }

    @Test
    fun `a private quiz of another user cannot be liked`() {
        val author = user("private-author")
        val stranger = user("private-stranger")
        val quizId = createQuiz(author, "Like private quiz", visibility = "PRIVATE")

        val res = like(quizId, stranger).then().statusCode(404).extract()
        assertThat(res.jsonPath().getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(likedQuizIds(stranger)).doesNotContain(quizId)
    }

    @Test
    fun `an author can like their own private quiz`() {
        val author = user("own-author")
        val quizId = createQuiz(author, "Like own quiz", visibility = "PRIVATE")

        like(quizId, author).then().statusCode(201)
    }

    @Test
    fun `a friend quiz can be liked only once the friendship is accepted`() {
        val author = user("friend-author")
        val friend = user("friend-fan")
        val quizId = createQuiz(author, "Like friend quiz", visibility = "FRIEND")

        val requestId = post("/api/v1/friend-requests", mapOf("targetUserId" to "like-friend-fan-0001"), author)
            .then().statusCode(201).extract().jsonPath().getString("id")
        like(quizId, friend).then().statusCode(404)

        post("/api/v1/friend-requests/$requestId/response", mapOf("accept" to true), friend).then().statusCode(200)
        like(quizId, friend).then().statusCode(201)
    }

    @Test
    fun `an unknown quiz cannot be liked`() {
        like("00000000-0000-0000-0000-000000000000", user("unknown-fan")).then().statusCode(404)
    }

    @Test
    fun `the liked search lists the caller's likes, most recent first, and needs a token`() {
        val author = user("search-author")
        val fan = user("search-fan")
        val first = createQuiz(author, "Liked search first")
        val second = createQuiz(author, "Liked search second")
        createQuiz(author, "Liked search ignored")
        like(first, fan).then().statusCode(201)
        // liked_at has a sub-second precision, so a short pause is enough to order the two likes.
        Thread.sleep(20)
        like(second, fan).then().statusCode(201)

        val res = get("/api/v1/quizzes/search?liked=true&sort=LIKED_AT", fan).then().statusCode(200).extract()
        assertThat(res.jsonPath().getList<String>("items.id")).containsExactly(second, first)
        assertThat(res.jsonPath().getLong("totalElements")).isEqualTo(2L)

        get("/api/v1/quizzes/search?liked=true").then().statusCode(401)
        get("/api/v1/quizzes/search?sort=LIKED_AT").then().statusCode(401)
        get("/api/v1/quizzes/search?sort=LIKED_AT", fan).then().statusCode(400)
    }

    @Test
    fun `a valid token without the USER role is refused with 403 but can still read the liked search`() {
        val author = user("norole-author")
        val quizId = createQuiz(author, "Like no role quiz")
        // A real Keycloak token whose realm does not map USER into the flat `roles` claim.
        val noRole = tokenFor("token-like-norole", subject = "like-norole-0001", roles = emptyList())

        like(quizId, noRole).then().statusCode(403)
        get("/api/v1/quiz-likes", noRole).then().statusCode(403)
        get("/api/v1/quizzes/search?liked=true", noRole).then().statusCode(200)
    }
}

