package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.restassured.response.Response
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.util.UUID

/**
 * Recording and reading games end to end: `POST /api/v1/quiz-games`, `GET /api/v1/quiz-games` and
 * `GET /api/v1/quiz-progression`. Every test uses its own users, because the Testcontainers
 * database is shared across the class.
 */
class QuizPlayTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun subject(name: String) = "play-$name-0001"

    private fun user(name: String) = tokenFor("token-play-$name", subject = subject(name), roles = listOf("USER"))

    private fun createQuiz(
        token: String,
        name: String = "Flore des prés",
        visibility: String = "GLOBAL",
        taxa: List<String> = (1..8).map { "$it" },
    ): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to visibility,
                "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    private fun wrong(correct: String, answered: String) =
        mapOf("correctTaxonId" to correct, "reason" to "WRONG_ANSWER", "answeredTaxonId" to answered)

    private fun game(
        quizId: String,
        id: String? = UUID.randomUUID().toString(),
        status: String = "COMPLETED",
        plantCount: Int = 8,
        questionCount: Int = 16,
        errors: List<Map<String, Any?>>? = emptyList(),
        rightAnswerCount: Int = questionCount - errors.orEmpty().size,
        durationSeconds: Long = 120,
        startedAt: String = "2026-07-06T19:58:00Z",
        finishedAt: String = "2026-07-06T20:00:00Z",
        settings: Map<String, Any?> = mapOf(
            "level" to "DISCOVERY", "plantCount" to plantCount, "photosPerQuestion" to 3, "names" to "BOTH", "timeLimitSeconds" to null,
        ),
    ): Map<String, Any?> = buildMap {
        id?.let { put("id", it) }
        put("quizId", quizId)
        put("status", status)
        put("settings", settings)
        put("questionCount", questionCount)
        put("rightAnswerCount", rightAnswerCount)
        put("durationSeconds", durationSeconds)
        put("startedAt", startedAt)
        put("finishedAt", finishedAt)
        errors?.let { put("errors", it) }
    }

    private fun record(body: Map<String, Any?>, token: String): Response = post("/api/v1/quiz-games", body, token)

    private fun history(token: String, query: String = "") =
        get("/api/v1/quiz-games$query", token).then().statusCode(200).extract().jsonPath()

    private fun progression(token: String, query: String = "") =
        get("/api/v1/quiz-progression$query", token).then().statusCode(200).extract().jsonPath()

    private fun refused(body: Map<String, Any?>, token: String, code: String) {
        val before = history(token).getLong("totalElements")
        assertThat(record(body, token).then().statusCode(400).extract().jsonPath().getString("code")).isEqualTo(code)
        assertThat(history(token).getLong("totalElements")).isEqualTo(before)
    }

    private fun insertImage(taxonId: String, gbifId: Long) {
        val observationId = jdbcClient.sql(
            "insert into observation (taxon_id, gbif_id, event_date, institution_code) " +
                "values (:taxon, :gbif, '2024-05-01', 'iNaturalist') returning id",
        ).param("taxon", taxonId).param("gbif", gbifId).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                "values (:observation, 'STILL_IMAGE', :url, 'CC_BY', 'Jane Doe')",
        ).param("observation", observationId).param("url", "https://example.org/$gbifId.jpg").update()
    }

    @Test
    fun `an unauthenticated caller can neither record a game nor read the history or the progression`() {
        get("/api/v1/quiz-games").then().statusCode(401)
        get("/api/v1/quiz-progression").then().statusCode(401)
        post("/api/v1/quiz-games", game(UUID.randomUUID().toString())).then().statusCode(401)
    }

    @Test
    fun `a completed game is recorded with its id, its numbers, its settings and its mistakes`() {
        val player = user("completed")
        val quizId = createQuiz(player)
        val id = UUID.randomUUID().toString()
        val errors = listOf(
            wrong("1", "2"),
            mapOf("correctTaxonId" to "3", "reason" to "SKIPPED"),
            mapOf("correctTaxonId" to "4", "reason" to "TIME_UP"),
        )

        val recorded = record(game(quizId, id = id, errors = errors), player).then().statusCode(201).extract().jsonPath()

        assertThat(recorded.getString("id")).isEqualTo(id)
        assertThat(recorded.getString("userId")).isEqualTo(subject("completed"))
        assertThat(recorded.getInt("rightAnswerCount")).isEqualTo(13)
        assertThat(recorded.getInt("questionCount")).isEqualTo(16)
        assertThat(recorded.getString("settings.level")).isEqualTo("DISCOVERY")
        assertThat(recorded.getInt("settings.plantCount")).isEqualTo(8)
        assertThat(recorded.getList<String>("errors.reason")).containsExactly("WRONG_ANSWER", "SKIPPED", "TIME_UP")
        assertThat(recorded.getList<String?>("errors.answeredTaxonId")).containsExactly("2", null, null)
        assertThat(recorded.getMap<String, Any?>("").keys).doesNotContain("score")

        val listed = history(player)
        assertThat(listed.getList<String>("items.id")).containsExactly(id)
        assertThat(listed.getString("items[0].status")).isEqualTo("COMPLETED")

        val progress = progression(player, "?quizId=$quizId")
        assertThat(progress.getList<Any>("").size).isEqualTo(1)
        assertThat(progress.getInt("[0].timesPlayed")).isEqualTo(1)
        assertThat(progress.getString("[0].userId")).isEqualTo(subject("completed"))
        assertThat(progress.getString("[0].quizId")).isEqualTo(quizId)
        assertThat(Instant.parse(progress.getString("[0].lastPlayedAt"))).isEqualTo(Instant.parse("2026-07-06T20:00:00Z"))
        assertThat(progress.getMap<String, Any?>("[0]").keys).doesNotContain("bestScore")
    }

    @Test
    fun `an Expert game carries its settings in the history`() {
        val player = user("expert")
        val quizId = createQuiz(player, taxa = (1..10).map { "$it" })
        val settings = mapOf("level" to "EXPERT", "plantCount" to 10, "photosPerQuestion" to 1, "names" to "SCIENTIFIC", "timeLimitSeconds" to 20)

        record(game(quizId, questionCount = 20, settings = settings), player).then().statusCode(201)

        val listed = history(player)
        assertThat(listed.getString("items[0].settings.level")).isEqualTo("EXPERT")
        assertThat(listed.getInt("items[0].settings.plantCount")).isEqualTo(10)
        assertThat(listed.getInt("items[0].settings.photosPerQuestion")).isEqualTo(1)
        assertThat(listed.getString("items[0].settings.names")).isEqualTo("SCIENTIFIC")
        assertThat(listed.getInt("items[0].settings.timeLimitSeconds")).isEqualTo(20)
    }

    @Test
    fun `a flawless game sent without its list of mistakes has an empty list`() {
        val player = user("flawless")
        val quizId = createQuiz(player)

        val recorded = record(game(quizId, errors = null), player).then().statusCode(201).extract().jsonPath()

        assertThat(recorded.getList<Any>("errors")).isEmpty()
    }

    @Test
    fun `a game without an id or with a malformed id is refused and records nothing`() {
        val player = user("no-id")
        val quizId = createQuiz(player)

        record(game(quizId, id = null), player).then().statusCode(400)
        refused(game(quizId, id = "not-a-uuid"), player, "INVALID_GAME")
        assertThat(history(player).getLong("totalElements")).isEqualTo(0L)
    }

    @Test
    fun `the same game sent twice answers 201 then 200 and is recorded once`() {
        val player = user("twice")
        val quizId = createQuiz(player)
        val body = game(quizId, errors = listOf(wrong("1", "2")))

        val first = record(body, player).then().statusCode(201).extract().asString()
        val second = record(body, player).then().statusCode(200).extract().asString()

        assertThat(second).isEqualTo(first)
        assertThat(history(player).getLong("totalElements")).isEqualTo(1L)
        assertThat(progression(player, "?quizId=$quizId").getInt("[0].timesPlayed")).isEqualTo(1)
    }

    @Test
    fun `a second sending with other values returns the game first recorded`() {
        val player = user("twice-changed")
        val quizId = createQuiz(player)
        val id = UUID.randomUUID().toString()
        record(game(quizId, id = id), player).then().statusCode(201)

        val again = record(game(quizId, id = id, plantCount = 4, questionCount = 8), player).then().statusCode(200).extract().jsonPath()

        assertThat(again.getInt("questionCount")).isEqualTo(16)
        assertThat(progression(player, "?quizId=$quizId").getInt("[0].timesPlayed")).isEqualTo(1)
    }

    @Test
    fun `a game id recorded by another user is refused with 409 and shows nothing of the other game`() {
        val owner = user("id-owner")
        val other = user("id-other")
        val quizId = createQuiz(owner)
        val id = UUID.randomUUID().toString()
        record(game(quizId, id = id), owner).then().statusCode(201)

        val conflict = record(game(quizId, id = id), other).then().statusCode(409).extract()

        assertThat(conflict.jsonPath().getString("code")).isEqualTo("GAME_ID_CONFLICT")
        assertThat(conflict.asString()).doesNotContain(subject("id-owner"))
        assertThat(history(other).getLong("totalElements")).isEqualTo(0L)
        assertThat(progression(other).getList<Any>("")).isEmpty()
    }

    @Test
    fun `a game on an unknown quiz answers 404`() {
        val player = user("unknown-quiz")

        val body = record(game(UUID.randomUUID().toString()), player).then().statusCode(404).extract().jsonPath()

        assertThat(body.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
    }

    @Test
    fun `an invalid game answers 400 with INVALID_GAME and records nothing`() {
        val player = user("invalid-game")
        val quizId = createQuiz(player)
        val six = createQuiz(player, taxa = (1..6).map { "$it" })

        refused(game(quizId, durationSeconds = -1), player, "INVALID_GAME")
        refused(game(quizId, startedAt = "2026-07-06T20:00:01Z", finishedAt = "2026-07-06T20:00:00Z"), player, "INVALID_GAME")
        refused(game(quizId, questionCount = 16, rightAnswerCount = 13, errors = listOf(wrong("1", "2"), wrong("3", "4"))), player, "INVALID_GAME")
        refused(game(quizId, plantCount = 4, questionCount = 9), player, "INVALID_GAME")
        refused(game(six, plantCount = 8), player, "INVALID_GAME")
    }

    @Test
    fun `invalid mistakes answer 400 with their code and record nothing`() {
        val player = user("invalid-errors")
        val quizId = createQuiz(player)
        val skipped = mapOf("correctTaxonId" to "1", "reason" to "SKIPPED")

        refused(game(quizId, errors = listOf(wrong("ZZ99", "1"))), player, "UNKNOWN_QUIZ_SPECIES")
        refused(game(quizId, errors = listOf(skipped, skipped, skipped)), player, "INVALID_GAME_ERRORS")
        refused(game(quizId, errors = listOf(wrong("1", "1"))), player, "INVALID_GAME_ERRORS")
        refused(game(quizId, errors = listOf(wrong("1", ""))), player, "INVALID_GAME_ERRORS")
        refused(game(quizId, errors = listOf(mapOf("correctTaxonId" to "1", "reason" to "WRONG_ANSWER"))), player, "INVALID_GAME_ERRORS")
        refused(game(quizId, errors = listOf(skipped + ("answeredTaxonId" to "2"))), player, "INVALID_GAME_ERRORS")
    }

    @Test
    fun `valid edge cases answer 201`() {
        val player = user("edges")
        val quizId = createQuiz(player)
        val four = createQuiz(player, taxa = (1..4).map { "$it" })

        record(game(quizId, errors = listOf(wrong("1", "6Z5L7"))), player).then().statusCode(201)
        record(game(quizId, durationSeconds = 0, startedAt = "2026-07-06T20:00:00Z", finishedAt = "2026-07-06T20:00:00Z"), player)
            .then().statusCode(201)
        record(game(quizId, status = "ABANDONED", rightAnswerCount = 5, errors = listOf(wrong("1", "2"))), player).then().statusCode(201)
        val twoPerSpecies = (1..4).flatMap { listOf(wrong("$it", "6Z5L7"), wrong("$it", "7AAA")) }
        record(game(four, plantCount = 4, questionCount = 8, errors = twoPerSpecies), player).then().statusCode(201)
    }

    @Test
    fun `mistakes are kept in the order sent, including two identical ones`() {
        val player = user("repeated")
        val quizId = createQuiz(player)
        val errors = listOf(wrong("1", "2"), wrong("3", "4"), wrong("1", "2"), wrong("3", "5"))

        record(game(quizId, errors = errors), player).then().statusCode(201)

        val listed = history(player)
        assertThat(listed.getList<String>("items[0].errors.correctTaxonId")).containsExactly("1", "3", "1", "3")
        assertThat(listed.getList<String>("items[0].errors.answeredTaxonId")).containsExactly("2", "4", "2", "5")
    }

    @Test
    fun `times are exchanged as instants in UTC`() {
        val player = user("utc")
        val quizId = createQuiz(player)

        record(game(quizId, startedAt = "2026-07-06T21:58:00+02:00", finishedAt = "2026-07-06T22:00:00+02:00"), player)
            .then().statusCode(201)
        record(game(quizId, startedAt = "2026-07-06T19:58:00", finishedAt = "2026-07-06T20:00:00"), player).then().statusCode(400)

        assertThat(history(player).getString("items[0].finishedAt")).isEqualTo("2026-07-06T20:00:00Z")
        assertThat(progression(player).getString("[0].lastPlayedAt")).isEqualTo("2026-07-06T20:00:00Z")
    }

    @Test
    fun `abandoned games leave the progression unchanged`() {
        val player = user("abandoned")
        val quizId = createQuiz(player)
        fun abandoned(finishedAt: String) = game(quizId, status = "ABANDONED", rightAnswerCount = 2, finishedAt = finishedAt)

        record(abandoned("2026-07-06T20:00:00Z"), player).then().statusCode(201)
        assertThat(progression(player).getList<Any>("")).isEmpty()

        record(game(quizId), player).then().statusCode(201)
        record(abandoned("2026-07-07T20:00:00Z"), player).then().statusCode(201)

        val progress = progression(player, "?quizId=$quizId")
        assertThat(progress.getInt("[0].timesPlayed")).isEqualTo(1)
        assertThat(progress.getString("[0].lastPlayedAt")).isEqualTo("2026-07-06T20:00:00Z")
    }

    @Test
    fun `the progression has one entry per completed quiz and an older game sent late keeps the last played time`() {
        val player = user("progression")
        val first = createQuiz(player)
        val second = createQuiz(player)
        record(game(first), player).then().statusCode(201)
        record(game(second), player).then().statusCode(201)
        record(game(first, startedAt = "2026-07-01T19:58:00Z", finishedAt = "2026-07-01T20:00:00Z"), player).then().statusCode(201)

        assertThat(progression(player).getList<String>("quizId").toSet()).isEqualTo(setOf(first, second))
        val onFirst = progression(player, "?quizId=$first")
        assertThat(onFirst.getList<Any>("").size).isEqualTo(1)
        assertThat(onFirst.getInt("[0].timesPlayed")).isEqualTo(2)
        assertThat(onFirst.getString("[0].lastPlayedAt")).isEqualTo("2026-07-06T20:00:00Z")
        assertThat(progression(player, "?quizId=${UUID.randomUUID()}").getList<Any>("")).isEmpty()
    }

    @Test
    fun `the history lists completed and abandoned games, the latest end time first`() {
        val player = user("order")
        val completedOn = createQuiz(player)
        val abandonedOn = createQuiz(player)
        record(game(completedOn, errors = listOf(wrong("1", "2"))), player).then().statusCode(201)
        record(
            game(abandonedOn, status = "ABANDONED", rightAnswerCount = 2, errors = listOf(wrong("3", "4")), finishedAt = "2026-07-06T21:00:00Z"),
            player,
        ).then().statusCode(201)

        val listed = history(player)

        assertThat(listed.getList<String>("items.status")).containsExactly("ABANDONED", "COMPLETED")
        assertThat(listed.getList<String>("items.quizId")).containsExactly(abandonedOn, completedOn)
        assertThat(listed.getList<String>("items[0].errors.correctTaxonId")).containsExactly("3")
        assertThat(listed.getList<String>("items[1].errors.correctTaxonId")).containsExactly("1")
    }

    @Test
    fun `a user who never recorded a game reads an empty page`() {
        val listed = history(user("nothing"))

        assertThat(listed.getList<Any>("items")).isEmpty()
        assertThat(listed.getInt("page")).isEqualTo(0)
        assertThat(listed.getInt("size")).isEqualTo(20)
        assertThat(listed.getLong("totalElements")).isEqualTo(0L)
        assertThat(listed.getInt("totalPages")).isEqualTo(0)
    }

    @Test
    fun `the second page of 25 games has the 5 oldest and the total, and the size is at most 100`() {
        val player = user("pages")
        val quizId = createQuiz(player)
        val ids = (1..25).map { day ->
            val id = UUID.randomUUID().toString()
            val date = "2026-06-%02d".format(day)
            record(game(quizId, id = id, startedAt = "${date}T19:58:00Z", finishedAt = "${date}T20:00:00Z"), player).then().statusCode(201)
            id
        }

        val firstPage = history(player)
        assertThat(firstPage.getList<String>("items.id")).isEqualTo(ids.reversed().take(20))

        val secondPage = history(player, "?page=1")
        assertThat(secondPage.getList<String>("items.id")).isEqualTo(ids.take(5).reversed())
        assertThat(secondPage.getInt("page")).isEqualTo(1)
        assertThat(secondPage.getInt("size")).isEqualTo(20)
        assertThat(secondPage.getLong("totalElements")).isEqualTo(25L)
        assertThat(secondPage.getInt("totalPages")).isEqualTo(2)

        assertThat(history(player, "?size=500").getInt("size")).isEqualTo(100)
        assertThat(history(player, "?size=10&page=2").getList<String>("items.id")).isEqualTo(ids.take(5).reversed())
    }

    @Test
    fun `the quizId parameter restricts the history to one quiz`() {
        val player = user("filter")
        val first = createQuiz(player)
        val second = createQuiz(player)
        record(game(first), player).then().statusCode(201)
        record(game(first, finishedAt = "2026-07-06T21:00:00Z"), player).then().statusCode(201)
        record(game(second), player).then().statusCode(201)

        val onFirst = history(player, "?quizId=$first")
        assertThat(onFirst.getList<String>("items.quizId")).containsExactly(first, first)
        assertThat(onFirst.getLong("totalElements")).isEqualTo(2L)

        val neverPlayed = history(player, "?quizId=${createQuiz(player)}")
        assertThat(neverPlayed.getList<Any>("items")).isEmpty()
        assertThat(neverPlayed.getLong("totalElements")).isEqualTo(0L)
        assertThat(history(player, "?quizId=${UUID.randomUUID()}").getList<Any>("items")).isEmpty()
    }

    @Test
    fun `a game on a readable quiz carries the name of the quiz and a photo with its credit`() {
        val player = user("named")
        insertImage("PLAY7002", 97000200)
        val quizId = createQuiz(player, name = "Arbres de France", taxa = listOf("PLAY7001", "PLAY7002", "PLAY7003", "PLAY7004"))
        val withoutPhoto = createQuiz(player, name = "Sans photo", taxa = listOf("PLAY7101", "PLAY7102", "PLAY7103", "PLAY7104"))
        record(game(quizId, plantCount = 4, questionCount = 8), player).then().statusCode(201)
        record(game(withoutPhoto, plantCount = 4, questionCount = 8, finishedAt = "2026-07-06T19:59:00Z"), player).then().statusCode(201)

        val listed = history(player)

        assertThat(listed.getList<String>("items.quizName")).containsExactly("Arbres de France", "Sans photo")
        assertThat(listed.getString("items[0].quizPhoto.url")).isEqualTo("https://example.org/97000200.jpg")
        assertThat(listed.getString("items[0].quizPhoto.licenseType")).isEqualTo("CC_BY")
        assertThat(listed.getString("items[0].quizPhoto.attributionText").contains("Jane Doe")).isEqualTo(true)
        assertThat(listed.get<Any?>("items[1].quizPhoto")).isNull()
    }

    @Test
    fun `a game on a private quiz of another user is listed with neither the name nor a photo`() {
        val author = user("private-author")
        val player = user("private-player")
        insertImage("PLAY7201", 97020100)
        val quizId = createQuiz(author, name = "Secret", visibility = "PRIVATE", taxa = listOf("PLAY7201", "PLAY7202", "PLAY7203", "PLAY7204"))
        record(game(quizId, plantCount = 4, questionCount = 8), player).then().statusCode(201)

        val listed = history(player)

        assertThat(listed.getList<String>("items.quizId")).containsExactly(quizId)
        assertThat(listed.get<Any?>("items[0].quizName")).isNull()
        assertThat(listed.get<Any?>("items[0].quizPhoto")).isNull()
        assertThat(get("/api/v1/quiz-games", player).asString()).doesNotContain("Secret")
    }

    @Test
    fun `the status restricts the history and its totals to the games of that status`() {
        val player = user("status-filter")
        val quizId = createQuiz(player)
        val completed = (1..3).map { minute ->
            UUID.randomUUID().toString().also {
                record(game(quizId, id = it, finishedAt = "2026-07-06T20:0$minute:00Z"), player).then().statusCode(201)
            }
        }
        val abandoned = UUID.randomUUID().toString()
        record(
            game(quizId, id = abandoned, status = "ABANDONED", rightAnswerCount = 4, finishedAt = "2026-07-06T20:05:00Z"),
            player,
        ).then().statusCode(201)

        val completedOnly = history(player, "?status=COMPLETED")
        assertThat(completedOnly.getList<String>("items.id")).isEqualTo(completed.reversed())
        assertThat(completedOnly.getLong("totalElements")).isEqualTo(3L)

        val abandonedOnly = history(player, "?status=ABANDONED")
        assertThat(abandonedOnly.getList<String>("items.id")).containsExactly(abandoned)
        assertThat(abandonedOnly.getLong("totalElements")).isEqualTo(1L)

        assertThat(history(player).getLong("totalElements")).isEqualTo(4L)
        assertThat(history(player, "?status=COMPLETED&quizId=${createQuiz(player)}").getLong("totalElements")).isEqualTo(0L)
    }

    @Test
    fun `a status that is not the end of a game is refused with 400`() {
        val player = user("status-refused")

        get("/api/v1/quiz-games?status=IN_PROGRESS", player).then().statusCode(400)
        get("/api/v1/quiz-games?status=done", player).then().statusCode(400)
    }

    @Test
    fun `the status does not change who can read the history`() {
        val withoutRole = tokenFor("token-play-status-no-role", subject = subject("status-no-role"), roles = emptyList())

        get("/api/v1/quiz-games?status=COMPLETED").then().statusCode(401)
        get("/api/v1/quiz-games?status=COMPLETED", withoutRole).then().statusCode(403)
        get("/api/v1/quiz-games?status=done").then().statusCode(401)
    }

    @Test
    fun `a completed game on a quiz made private is listed without the name or a photo when the status is set`() {
        val author = user("status-private-author")
        val player = user("status-private-player")
        insertImage("PLAY7301", 97030100)
        val quizId = createQuiz(author, name = "Devenu secret", visibility = "PRIVATE", taxa = listOf("PLAY7301", "PLAY7302", "PLAY7303", "PLAY7304"))
        record(game(quizId, plantCount = 4, questionCount = 8), player).then().statusCode(201)

        val listed = history(player, "?status=COMPLETED")

        assertThat(listed.getList<String>("items.quizId")).containsExactly(quizId)
        assertThat(listed.get<Any?>("items[0].quizName")).isNull()
        assertThat(listed.get<Any?>("items[0].quizPhoto")).isNull()
    }

    @Test
    fun `a game on a FRIEND quiz is named once the friendship is accepted`() {
        val author = user("friend-author")
        val player = user("friend-player")
        val quizId = createQuiz(author, name = "Entre amis", visibility = "FRIEND")
        record(game(quizId), player).then().statusCode(201)

        assertThat(history(player).get<Any?>("items[0].quizName")).isNull()

        val requestId = post("/api/v1/friend-requests", mapOf("targetUserId" to subject("friend-player")), author)
            .then().statusCode(201).extract().jsonPath().getString("id")
        post("/api/v1/friend-requests/$requestId/response", mapOf("accept" to true), player).then().statusCode(200)

        assertThat(history(player).getString("items[0].quizName")).isEqualTo("Entre amis")
        assertThat(history(author).getList<Any>("items")).isEmpty()
    }
}
