package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage

/**
 * The search endpoint announces and returns the same page envelope: `items`, `page`, `size`,
 * `totalElements`, `totalPages` — with clamped paging and GLOBAL-only visibility for anonymous
 * callers. Shared Testcontainers database, so counts are asserted relative to the response itself.
 */
class QuizSearchTest : BaseWebTest() {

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

    @Test
    fun `search returns the full page envelope with clamped paging`() {
        val author = tokenFor("token-search-author", subject = "search-author-1", roles = listOf("USER"))
        val globalId = createQuiz(author, "Envelope global quiz")
        createQuiz(author, "Envelope private quiz", visibility = "PRIVATE")

        // size=2 keeps the page small; the envelope must stay self-consistent whatever is seeded.
        val res = get("/api/v1/quizzes/search?size=2&page=0").then().statusCode(200).extract()

        val items = res.jsonPath().getList<Map<String, Any>>("items")
        val page = res.jsonPath().getInt("page")
        val size = res.jsonPath().getInt("size")
        val totalElements = res.jsonPath().getLong("totalElements")
        val totalPages = res.jsonPath().getInt("totalPages")

        assertThat(page).isEqualTo(0)
        assertThat(size).isEqualTo(2)
        assertThat(totalElements).isGreaterThanOrEqualTo(1L)
        assertThat(totalPages).isEqualTo(((totalElements + size - 1) / size).toInt())
        assertThat(items.map { it["visibility"] }).isEqualTo(List(items.size) { "GLOBAL" })
        assertThat(res.jsonPath().getList<String>("items.id")).contains(globalId)
    }

    @Test
    fun `a page past the last one returns an empty items list and HTTP 200`() {
        val res = get("/api/v1/quizzes/search?size=20&page=1000").then().statusCode(200).extract()

        assertThat(res.jsonPath().getInt("page")).isEqualTo(1000)
        assertThat(res.jsonPath().getInt("size")).isEqualTo(20)
        assertThat(res.jsonPath().getList<Any>("items")).isEqualTo(emptyList<Any>())
        assertThat(res.jsonPath().getLong("totalElements")).isGreaterThanOrEqualTo(0L)
    }

    @Test
    fun `size above the maximum is clamped to 100 in the announced envelope`() {
        val res = get("/api/v1/quizzes/search?size=500").then().statusCode(200).extract()

        assertThat(res.jsonPath().getInt("size")).isEqualTo(100)
    }

    @Test
    fun `an anonymous caller never sees a private quiz`() {
        val author = tokenFor("token-search-author-2", subject = "search-author-2", roles = listOf("USER"))
        createQuiz(author, "Envelope hidden quiz", visibility = "PRIVATE")

        // The visibility filter is still bounded by the authorization guard: anonymous -> GLOBAL.
        val res = get("/api/v1/quizzes/search?visibility=PRIVATE&size=20").then().statusCode(200).extract()

        assertThat(res.jsonPath().getLong("totalElements")).isEqualTo(0L)
        assertThat(res.jsonPath().getList<Any>("items")).isEqualTo(emptyList<Any>())
    }

    @Test
    fun `the quiz search varies by language`() {
        get("/api/v1/quizzes/search").then().statusCode(200).extract().response().assertVariesByLanguage()
    }

    private fun subject(name: String) = "search-$name-0001"

    private fun user(name: String) = tokenFor("token-search-$name", subject = subject(name), roles = listOf("USER"))

    /**
     * The public quizzes of an author are this search. `visibility=GLOBAL` is what keeps the
     * other quizzes out for the callers who may otherwise read them: a friend and the author.
     */
    @Test
    fun `the GLOBAL community quizzes of an author are the same for an anonymous caller, a friend and the author`() {
        val author = user("public-author")
        val friend = user("public-friend")
        val global = (1..3).map { createQuiz(author, "Public quizzes global $it") }.toSet()
        createQuiz(author, "Public quizzes private 1", visibility = "PRIVATE")
        createQuiz(author, "Public quizzes private 2", visibility = "PRIVATE")
        createQuiz(author, "Public quizzes unlisted", visibility = "UNLISTED")
        createQuiz(author, "Public quizzes friend", visibility = "FRIEND")
        // A GLOBAL quiz of another author must not be counted.
        createQuiz(friend, "Public quizzes of the friend")
        val requestId = post("/api/v1/friend-requests", mapOf("targetUserId" to subject("public-friend")), author)
            .then().statusCode(201).extract().jsonPath().getString("id")
        post("/api/v1/friend-requests/$requestId/response", mapOf("accept" to true), friend).then().statusCode(200)

        val path = "/api/v1/quizzes/search?author=${subject("public-author")}&visibility=GLOBAL&type=USER_REGISTERED"
        listOf(null, friend, author).forEach { token ->
            val response = get(path, token).then().statusCode(200).extract().jsonPath()

            assertThat(response.getList<String>("items.id").toSet()).isEqualTo(global)
            assertThat(response.getLong("totalElements")).isEqualTo(3L)
            assertThat(response.getList<String>("items.visibility").toSet()).isEqualTo(setOf("GLOBAL"))
        }

        // Without the visibility filter the friend and the author do read more, which is why the
        // filter is part of the guarantee.
        val unfiltered = "/api/v1/quizzes/search?author=${subject("public-author")}&type=USER_REGISTERED"
        assertThat(get(unfiltered, friend).then().statusCode(200).extract().jsonPath().getLong("totalElements")).isEqualTo(4L)
    }
}
