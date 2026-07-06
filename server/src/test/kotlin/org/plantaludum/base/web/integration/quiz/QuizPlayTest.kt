package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class QuizPlayTest : BaseWebTest() {

    private fun createQuiz(token: String): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Flore des prés",
                "visibility" to "GLOBAL",
                "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    @Test
    fun `unauthenticated request cannot list game history`() {
        get("/api/v1/quiz-games").then().statusCode(401)
    }

    @Test
    fun `record a completed game, then it shows up in history and progression`() {
        val player = tokenFor("token-player", subject = "player-subject-1", roles = listOf("USER"))
        val quizId = createQuiz(player)

        post(
            "/api/v1/quiz-games",
            mapOf(
                "quizId" to quizId,
                "status" to "COMPLETED",
                "score" to 80,
                "durationSeconds" to 120,
                "startedAt" to "2026-07-06T10:00:00",
                "finishedAt" to "2026-07-06T10:02:00",
                "errors" to listOf(mapOf("correctTaxonId" to 1, "answeredTaxonId" to 2)),
            ),
            player,
        ).then().statusCode(201)

        val history = get("/api/v1/quiz-games", player).then().statusCode(200).extract()
        assertThat(history.jsonPath().getList<Any>("").size).isGreaterThanOrEqualTo(1)
        assertThat(history.jsonPath().getString("[0].status")).isEqualTo("COMPLETED")

        val progression = get("/api/v1/quiz-progression?quizId=$quizId", player).then().statusCode(200).extract()
        assertThat(progression.jsonPath().getList<Any>("").size).isEqualTo(1)
        assertThat(progression.jsonPath().getInt("[0].timesPlayed")).isEqualTo(1)
        assertThat(progression.jsonPath().getInt("[0].bestScore")).isEqualTo(80)
    }
}
