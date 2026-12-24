package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID

class QuizStatisticsTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private fun subject(name: String) = "stats-$name-0001"

    private fun user(name: String) = tokenFor("token-stats-$name", subject = subject(name), roles = listOf("USER"))

    private fun createQuiz(token: String): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Flore des prés",
                "visibility" to "GLOBAL",
                "species" to (1..8).map { mapOf("taxonId" to "$it", "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    private fun record(quizId: String, token: String, finishedAt: Instant, status: String = "COMPLETED") {
        post(
            "/api/v1/quiz-games",
            mapOf(
                "id" to UUID.randomUUID().toString(),
                "quizId" to quizId,
                "status" to status,
                "settings" to mapOf(
                    "level" to "DISCOVERY", "plantCount" to 8, "photosPerQuestion" to 3, "names" to "BOTH", "timeLimitSeconds" to null,
                ),
                "questionCount" to 16,
                "rightAnswerCount" to 16,
                "durationSeconds" to 120,
                "startedAt" to finishedAt.minusSeconds(120).toString(),
                "finishedAt" to finishedAt.toString(),
            ),
            token,
        ).then().statusCode(201)
    }

    private fun statistics(token: String, query: String = ""): JsonPath =
        get("/api/v1/quiz-statistics$query", token).then().statusCode(200).extract().jsonPath()

    private fun JsonPath.week(): Map<LocalDate, Int> =
        getList<Map<String, Any>>("week").associate { LocalDate.parse(it["date"] as String) to it["completedGameCount"] as Int }

    @Test
    fun `an anonymous caller is refused with 401 and a caller without the USER role with 403`() {
        get("/api/v1/quiz-statistics").then().statusCode(401)
        get("/api/v1/quiz-statistics", tokenFor("token-stats-norole", subject = subject("norole"))).then().statusCode(403)
    }

    @Test
    fun `a user who never played has no completed game and a week of seven days at zero`() {
        val response = statistics(user("empty"))

        assertThat(response.getInt("completedGameCount")).isEqualTo(0)
        val today = LocalDate.now(ZoneOffset.UTC)
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        assertThat(response.week()).isEqualTo((0L..6L).associate { monday.plusDays(it) to 0 })
    }

    @Test
    fun `completed games count, abandoned games and the games of another user do not`() {
        val player = user("player")
        val other = user("other")
        val quiz = createQuiz(player)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        record(quiz, player, now.minusSeconds(2))
        record(quiz, player, now.minusSeconds(1))
        record(quiz, player, now, status = "ABANDONED")
        // Older than any week that contains the request.
        record(quiz, player, now.minus(8, ChronoUnit.DAYS))
        record(quiz, other, now)

        val response = statistics(player)

        assertThat(response.getInt("completedGameCount")).isEqualTo(3)
        assertThat(response.week().values.sum()).isEqualTo(2)
        assertThat(statistics(other).getInt("completedGameCount")).isEqualTo(1)
    }

    @Test
    fun `a game counts on the day of its end time in the requested time zone`() {
        val player = user("zone")
        val quiz = createQuiz(player)
        val zone = ZoneId.of("Pacific/Kiritimati")
        // 12:00 UTC is 02:00 on the next day at UTC+14, so the two zones never agree on the date.
        val finishedAt = LocalDate.now(ZoneOffset.UTC).atTime(12, 0).toInstant(ZoneOffset.UTC).let {
            if (it.isAfter(Instant.now())) it.minus(1, ChronoUnit.DAYS) else it
        }
        record(quiz, player, finishedAt)

        val localDate = finishedAt.atZone(zone).toLocalDate()
        val utcDate = finishedAt.atZone(ZoneOffset.UTC).toLocalDate()
        assertThat(localDate).isEqualTo(utcDate.plusDays(1))
        statistics(player, "?timeZone=Pacific/Kiritimati").week()[localDate]?.let { assertThat(it).isEqualTo(1) }
        statistics(player).week()[utcDate]?.let { assertThat(it).isEqualTo(1) }
        assertThat(statistics(player, "?timeZone=Pacific/Kiritimati").week()[utcDate] ?: 0).isEqualTo(0)
    }

    @Test
    fun `an unknown time zone is refused with 400 and INVALID_TIME_ZONE`() {
        val response = get("/api/v1/quiz-statistics?timeZone=Mars/Olympus", user("badzone")).then().statusCode(400).extract()

        assertThat(response.jsonPath().getString("code")).isEqualTo("INVALID_TIME_ZONE")
    }

    private fun publicStatistics(name: String, query: String = "", token: String? = null): JsonPath =
        get("/api/v1/quiz-statistics/${subject(name)}$query", token).then().statusCode(200).extract().jsonPath()

    @Test
    fun `an anonymous caller reads the completed games and the week of a user`() {
        val player = user("public-player")
        val quiz = createQuiz(player)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        (1L..5L).forEach { record(quiz, player, now.minus(8, ChronoUnit.DAYS).minusSeconds(it)) }
        (1L..2L).forEach { record(quiz, player, now.minusSeconds(it), status = "ABANDONED") }

        val response = publicStatistics("public-player")

        assertThat(response.getMap<String, Any?>("").keys).isEqualTo(setOf("completedGameCount", "week"))
        assertThat(response.getInt("completedGameCount")).isEqualTo(5)
        assertThat(response.week().size).isEqualTo(7)
    }

    @Test
    fun `the public statistics of a user carry the same figures as their own statistics`() {
        val player = user("public-same")
        val quiz = createQuiz(player)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        record(quiz, player, now.minusSeconds(2))
        record(quiz, player, now.minusSeconds(1))
        record(quiz, player, now.minus(8, ChronoUnit.DAYS))

        val own = statistics(player, "?timeZone=Europe/Paris")
        val anonymous = publicStatistics("public-same", "?timeZone=Europe/Paris")
        val signedIn = publicStatistics("public-same", "?timeZone=Europe/Paris", token = user("public-same-reader"))

        assertThat(anonymous.getInt("completedGameCount")).isEqualTo(own.getInt("completedGameCount"))
        assertThat(anonymous.week()).isEqualTo(own.week())
        assertThat(signedIn.getInt("completedGameCount")).isEqualTo(3)
        assertThat(signedIn.week()).isEqualTo(own.week())
    }

    @Test
    fun `the public statistics of a user who never played are at zero`() {
        // The first authenticated request of the user records their profile.
        statistics(user("public-empty"))

        val response = publicStatistics("public-empty")

        assertThat(response.getInt("completedGameCount")).isEqualTo(0)
        val monday = LocalDate.now(ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        assertThat(response.week()).isEqualTo((0L..6L).associate { monday.plusDays(it) to 0 })
    }

    @Test
    fun `a game ended on Monday at 23h30 in Paris counts on Tuesday for a reader in Tokyo`() {
        val player = user("public-zone")
        val quiz = createQuiz(player)
        val tokyo = ZoneId.of("Asia/Tokyo")
        // The Monday of the week that Tokyo is in, so that the game is in the week returned
        // whatever the day of the run. The end time may be in the future: it is not compared with
        // the clock of the server.
        val monday = LocalDate.now(tokyo).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        record(quiz, player, monday.atTime(23, 30).atZone(ZoneId.of("Europe/Paris")).toInstant())

        val week = publicStatistics("public-zone", "?timeZone=Asia/Tokyo").week()

        assertThat(week[monday]).isEqualTo(0)
        assertThat(week[monday.plusDays(1)]).isEqualTo(1)
    }

    @Test
    fun `an unknown time zone is refused on the public statistics`() {
        statistics(user("public-badzone"))

        val response = get("/api/v1/quiz-statistics/${subject("public-badzone")}?timeZone=Mars/Olympus")
            .then().statusCode(400).extract()

        assertThat(response.jsonPath().getString("code")).isEqualTo("INVALID_TIME_ZONE")
    }

    @Test
    fun `a user that no account ever had and a malformed id are not found`() {
        listOf(subject("public-nobody"), "a b").forEach { id ->
            val response = get("/api/v1/quiz-statistics/$id").then().statusCode(404).extract()
            assertThat(response.jsonPath().getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND")
        }
    }

    @Test
    fun `the games of a deleted account are no longer served`() {
        val player = user("public-deleted")
        val quiz = createQuiz(player)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        (1L..12L).forEach { record(quiz, player, now.minusSeconds(it)) }
        assertThat(publicStatistics("public-deleted").getInt("completedGameCount")).isEqualTo(12)

        jdbc.update("DELETE FROM user_profile WHERE id = ?", subject("public-deleted"))

        val response = get("/api/v1/quiz-statistics/${subject("public-deleted")}").then().statusCode(404).extract()
        assertThat(response.jsonPath().getString("code")).isEqualTo("USER_PROFILE_NOT_FOUND")
    }

    @Test
    fun `an invalid token is refused on the public statistics`() {
        statistics(user("public-badtoken"))

        get("/api/v1/quiz-statistics/${subject("public-badtoken")}", "not-a-registered-token").then().statusCode(401)
    }
}
