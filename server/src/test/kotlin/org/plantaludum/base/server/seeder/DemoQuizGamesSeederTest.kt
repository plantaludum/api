package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.GameLevelDto
import org.plantaludum.base.quiz.application.port.`in`.GameNamesDto
import org.plantaludum.base.quiz.application.port.`in`.GameSettingsDto
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID

/**
 * Counts rows **in this test's own database**: `ModuleApiRegistry` is a static, process-wide
 * registry, so a seeder resolving `UserQuizGameApi` through it could reach another Spring context's
 * datasource (analyze A12). Asserting only "up did not throw" would miss exactly that failure.
 */
class DemoQuizGamesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository
    @Autowired lateinit var userQuizGameApi: UserQuizGameApi
    @Autowired lateinit var quizApi: QuizApi

    private val seederId = "quiz:demo-quiz-games"
    private val playerIds: List<String> =
        (1..5).map { UUID.nameUUIDFromBytes("demo-player:$it".toByteArray()).toString() }

    private fun playersInSql(): String = playerIds.joinToString(",") { "'$it'" }

    private fun count(sql: String, vararg args: Any): Int =
        jdbcTemplate.queryForObject(sql, Int::class.java, *args)!!

    private fun gameCount(status: String? = null): Int = if (status == null) {
        count("select count(*) from quiz_game where user_id in (${playersInSql()})")
    } else {
        count(
            "select count(*) from quiz_game where user_id in (${playersInSql()}) and status = ?",
            status,
        )
    }

    private fun progressionCount(): Int =
        count("select count(*) from quiz_progression where user_id in (${playersInSql()})")

    private fun quizCount(): Int = count("select count(*) from quiz")

    @BeforeEach
    fun clean() {
        runner.down(SeederType.DEV, only = seederId)
        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        history.deleteAll()
        // Safety net for an interrupted earlier run that left rows but no history entry.
        jdbcTemplate.update("delete from quiz_game where user_id in (${playersInSql()})")
        jdbcTemplate.update("delete from quiz_progression where user_id in (${playersInSql()})")
    }

    private fun seedQuizzesAndGames() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        runner.up(SeederType.DEV, only = seederId)
    }

    @Test
    fun `up records the deterministic COMPLETED and ABANDONED distribution via the use case`() {
        seedQuizzesAndGames()

        assertThat(gameCount("COMPLETED")).isEqualTo(120)
        assertThat(gameCount("ABANDONED")).isEqualTo(15)
        assertThat(gameCount()).isEqualTo(135)

        // Quiz k (1..15) gets 16-k COMPLETED games; quizzes 16..30 (and the others) get none.
        (1..15).forEach { k ->
            val quizId = UUID.nameUUIDFromBytes("quiz:demo-quizzes:$k".toByteArray()).toString()
            assertThat(
                count(
                    "select count(*) from quiz_game where quiz_id = ? and status = 'COMPLETED'",
                    quizId,
                ),
            ).isEqualTo(16 - k)
        }

        // Progression stays coherent: one row per (player, quiz) pair and 120 completions counted.
        assertThat(
            count(
                "select count(*) from (select user_id, quiz_id from quiz_progression " +
                    "where user_id in (${playersInSql()}) group by user_id, quiz_id " +
                    "having count(*) > 1) duplicated",
            ),
        ).isEqualTo(0)
        assertThat(
            count("select coalesce(sum(times_played), 0) from quiz_progression where user_id in (${playersInSql()})"),
        ).isEqualTo(120)
        assertThat(progressionCount() > 0).isTrue()
    }

    @Test
    fun `the seeded games have no score and carry valid settings and numbers`() {
        seedQuizzesAndGames()

        assertThat(
            count(
                "select count(*) from quiz_game g where g.user_id in (${playersInSql()}) and (" +
                    "g.plant_count <> (select count(*) from quiz_species s where s.quiz_id = g.quiz_id) " +
                    "or g.question_count <> 2 * g.plant_count " +
                    "or (g.status = 'COMPLETED' and g.right_answer_count <> g.question_count) " +
                    "or (g.status = 'ABANDONED' and g.right_answer_count >= g.question_count))",
            ),
        ).isEqualTo(0)
        assertThat(count("select count(distinct id) from quiz_game where user_id in (${playersInSql()})")).isEqualTo(135)
    }

    /**
     * The popularity counts the completed games and never read the score. Demo quiz `k` has
     * `16 - k` completed games, as before the score left, so the sort gives quizzes 1 to 15 in order.
     */
    @Test
    fun `the order by popularity is the same as before the score left`() {
        seedQuizzesAndGames()

        val byPopularity = runBlocking {
            quizApi.searchQuizzes(
                SearchQuizzesQuery(
                    callerId = null,
                    sort = QuizSortField.POPULARITY,
                    direction = SortDirection.DESC,
                    page = PageQuery(page = 0, size = 15),
                ),
            )
        }.getOrNull()!!

        assertThat(byPopularity.result.items.map { it.id }).isEqualTo(
            (1..15).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() },
        )
    }

    @Test
    fun `replay regenerates games and progression instead of accumulating them`() {
        seedQuizzesAndGames()
        assertThat(gameCount()).isEqualTo(135)
        val progressionBefore = progressionCount()

        runner.replay(seederId)

        assertThat(gameCount()).isEqualTo(135)
        assertThat(progressionCount()).isEqualTo(progressionBefore)
        assertThat(
            count("select coalesce(sum(times_played), 0) from quiz_progression where user_id in (${playersInSql()})"),
        ).isEqualTo(120)
    }

    @Test
    fun `down removes games and progression but leaves the demo quizzes in place`() {
        seedQuizzesAndGames()
        assertThat(quizCount()).isEqualTo(30)

        runner.down(SeederType.DEV, only = seederId)

        assertThat(gameCount()).isEqualTo(0)
        assertThat(progressionCount()).isEqualTo(0)
        assertThat(quizCount()).isEqualTo(30)
    }

    @Test
    fun `the seeder API resolves inside the test context and writes into this database`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        val quizId = UUID.nameUUIDFromBytes("quiz:demo-quizzes:1".toByteArray()).toString()
        val player = playerIds.first()
        val startedAt = Instant.parse("2026-01-20T12:00:00Z")

        val result = runBlocking {
            userQuizGameApi.recordUserQuizGame(
                RecordUserQuizGameCommand(
                    userId = player,
                    game = RecordUserQuizGameDtoIn(
                        id = UUID.randomUUID().toString(),
                        quizId = quizId,
                        status = GameStatusDto.COMPLETED,
                        settings = GameSettingsDto(GameLevelDto.DISCOVERY, 4, 3, GameNamesDto.BOTH),
                        questionCount = 8,
                        rightAnswerCount = 8,
                        durationSeconds = 60,
                        startedAt = startedAt,
                        finishedAt = startedAt.plusSeconds(60),
                    ),
                ),
            )
        }

        assertThat(result.isRight()).isTrue()
        assertThat(
            count(
                "select count(*) from quiz_game where user_id = ? and quiz_id = ?",
                player,
                quizId,
            ),
        ).isEqualTo(1)
        assertThat(
            count("select count(*) from quiz_progression where user_id = ? and quiz_id = ?", player, quizId),
        ).isEqualTo(1)
    }
}
