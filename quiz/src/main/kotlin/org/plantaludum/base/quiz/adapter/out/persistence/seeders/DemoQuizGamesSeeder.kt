package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import kotlinx.coroutines.runBlocking
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.application.port.`in`.GameLevelDto
import org.plantaludum.base.quiz.application.port.`in`.GameNamesDto
import org.plantaludum.base.quiz.application.port.`in`.GameSettingsDto
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * DEV seeder: un-even game history over the demo quizzes, so `sort=POPULARITY` has a non-trivial
 * order and the pagination can be exercised with real counters.
 *
 * Games are written through [UserQuizGameApi.recordUserQuizGame], the same use case as
 * `POST /api/v1/quiz-games`, so validation and `quiz_progression` stay coherent. The distribution
 * is deterministic: for demo quiz `k` (1..15) there are `max(0, 16 - k)` COMPLETED games and `k % 3`
 * ABANDONED games, spread over five synthetic players. Quizzes 1..10 keep their historical ids
 * (`quiz:demo-quizzes:1`..`10`), so games stay attached across `./seed replay quiz:demo-quizzes`.
 * Each game has a deterministic id, derived from its rank in the run.
 *
 * Idempotence: the use case writes on another connection (`withContextIO`), outside the runner's
 * transaction, so an interrupted run leaves games that the runner cannot roll back. Recording a
 * game id twice changes nothing, but a replay must also drop the games of a previous distribution.
 * Both [up] and [down] therefore begin by deleting the games and the progression of the synthetic
 * players only, which makes `replay` a regeneration.
 *
 * Editorial quizzes are played only when they already exist (a PROD seed run before this DEV one);
 * they are not required to demonstrate the sorts.
 */
@Component
internal class DemoQuizGamesSeeder(
    private val userQuizGameApi: UserQuizGameApi,
    private val quizRepository: QuizRepository,
    private val namedParameterJdbcTemplate: NamedParameterJdbcTemplate,
) : Seeder {

    override val module = "quiz"
    override val name = "demo-quiz-games"
    override val type = SeederType.DEV

    /** After `demo-quizzes` (order 30). */
    override val order = 35

    private val demoQuizCount = 15
    private val editorialQuizCount = 3

    /** Five deterministic synthetic players; they own no user row (columns carry no FK). */
    private val playerIds: List<String> =
        (1..5).map { UUID.nameUUIDFromBytes("demo-player:$it".toByteArray()).toString() }

    private fun demoQuizIds(): List<String> =
        (1..demoQuizCount).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }

    private fun editorialQuizIds(): List<String> =
        (0 until editorialQuizCount).map { UUID.nameUUIDFromBytes("quiz:editorial-quizzes:$it".toByteArray()).toString() }

    /** The existing quizzes, in the order of their ids above, with their number of species. */
    private fun existingQuizzes(): List<Pair<String, Int>> {
        val speciesCounts = quizRepository.findAllById(demoQuizIds() + editorialQuizIds()).associate { it.id to it.species.size }
        return (demoQuizIds() + editorialQuizIds()).mapNotNull { id -> speciesCounts[id]?.let { id to it } }
    }

    /**
     * Removes this seeder's footprint: games and progression of the synthetic players. Only
     * synthetic users are touched, so nothing real is ever deleted.
     *
     * Runs on an IO thread on purpose. `SeederRunner` wraps `up`/`down` in a transaction bound to
     * the calling thread; deleting progression there would hold row locks (or a unique-key gap)
     * while [UserQuizGameApi] writes through `withContextIO` on **another** connection. The two
     * would deadlock: this side waits for the coroutine, the write waits for this transaction to
     * commit. On a separate thread Spring hands out a fresh, auto-committed connection, so the
     * cleanup is visible before the games are recorded. The trade-off is that cleanup no longer
     * rolls back with the runner transaction. This is acceptable for DEV data, and it is what makes
     * `replay` a regeneration.
     */
    private suspend fun deleteSeededData() = withContextIO {
        val params = mapOf("userIds" to playerIds)
        namedParameterJdbcTemplate.update("DELETE FROM quiz_game WHERE user_id IN (:userIds)", params)
        namedParameterJdbcTemplate.update("DELETE FROM quiz_progression WHERE user_id IN (:userIds)", params)
    }

    override fun up() {
        val base = Instant.parse("2026-01-15T12:00:00Z")
        var sequence = 0

        runBlocking {
            // Idempotent preamble: a previous run may have been interrupted after some games were
            // written on another connection, before the history row existed.
            deleteSeededData()

            existingQuizzes().forEachIndexed { index, (quizId, speciesCount) ->
                val k = index + 1
                // Demo quizzes 1..15: decreasing popularity (15 down to 1 COMPLETED games).
                val completed = maxOf(0, 16 - k)
                repeat(completed) {
                    recordGame(quizId, speciesCount, GameStatusDto.COMPLETED, base, sequence++)
                }
                repeat(k % 3) {
                    recordGame(quizId, speciesCount, GameStatusDto.ABANDONED, base, sequence++)
                }
            }
        }
    }

    private suspend fun recordGame(
        quizId: String,
        speciesCount: Int,
        status: GameStatusDto,
        base: Instant,
        sequence: Int,
    ) {
        val player = playerIds[sequence % playerIds.size]
        val startedAt = base.minus((sequence % 28).toLong(), ChronoUnit.DAYS).plus(sequence.toLong(), ChronoUnit.MINUTES)
        val questionCount = 2 * speciesCount
        userQuizGameApi.recordUserQuizGame(
            RecordUserQuizGameCommand(
                userId = player,
                game = RecordUserQuizGameDtoIn(
                    id = UUID.nameUUIDFromBytes("demo-game:$sequence".toByteArray()).toString(),
                    quizId = quizId,
                    status = status,
                    settings = GameSettingsDto(
                        level = GameLevelDto.DISCOVERY,
                        plantCount = speciesCount,
                        photosPerQuestion = 3,
                        names = GameNamesDto.BOTH,
                        timeLimitSeconds = null,
                    ),
                    questionCount = questionCount,
                    // No mistake is seeded: a completed game found every answer, and an abandoned
                    // one stopped halfway.
                    rightAnswerCount = if (status == GameStatusDto.COMPLETED) questionCount else questionCount / 2,
                    durationSeconds = 180L + (sequence % 120),
                    startedAt = startedAt,
                    finishedAt = startedAt.plus(5, ChronoUnit.MINUTES),
                ),
            ),
        ).onLeft { error("Failed to seed a $status game for quiz $quizId: ${it.message}") }
    }

    override fun down() {
        runBlocking { deleteSeededData() }
    }
}
