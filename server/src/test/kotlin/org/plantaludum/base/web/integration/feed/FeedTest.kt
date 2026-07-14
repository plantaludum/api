package org.plantaludum.base.web.integration.feed

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class FeedTest : BaseWebTest() {

    private fun createGlobalQuiz(token: String, name: String): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to "GLOBAL",
                "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    @Test
    fun `feed is public and returns the latest quizzes newest-first as QUIZ items`() {
        val author = tokenFor("token-author", subject = "feed-author-1", roles = listOf("USER"))
        val older = createGlobalQuiz(author, "Feed older quiz")
        val newer = createGlobalQuiz(author, "Feed newer quiz")

        // No Authorization header: the feed must be reachable anonymously (GLOBAL quizzes).
        val res = get("/api/v1/feed").then().statusCode(200).extract()

        assertThat(res.jsonPath().getLong("totalElements")).isGreaterThanOrEqualTo(2)
        assertThat(res.jsonPath().getString("items[0].type")).isEqualTo("QUIZ")
        // Newest first: the most recently created quiz leads the feed.
        assertThat(res.jsonPath().getString("items[0].quiz.id")).isEqualTo(newer)

        val ids = res.jsonPath().getList<String>("items.quiz.id")
        assertThat(ids).contains(older)
        assertThat(ids).contains(newer)
    }
}
