package org.plantaludum.base.quiz.adapter.out.persistence.game

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.game.GameRecording
import org.plantaludum.base.quiz.application.port.out.game.ReadUserQuizStatisticsPort
import org.plantaludum.base.quiz.application.port.out.game.RecordUserQuizGamePort
import org.plantaludum.base.quiz.domain.game.GameErrorReason
import org.plantaludum.base.quiz.domain.game.GameLevel
import org.plantaludum.base.quiz.domain.game.GameNames
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.game.answeredTaxonId
import org.plantaludum.base.quiz.domain.game.reason
import org.plantaludum.base.quiz.domain.progression.UserQuizProgressionId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal class UserQuizGamePersistenceAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : FindUserQuizGamePort, RecordUserQuizGamePort, ReadUserQuizStatisticsPort {

    private val transaction = TransactionTemplate(transactionManager)

    override suspend fun findPage(
        userId: String,
        quizId: String?,
        status: GameStatus?,
        page: PageQuery,
    ): Either<WorkflowError, PagedResult<UserQuizGame>> = withContextIO {
        either {
            val filter = listOfNotNull(
                "user_id = :userId",
                quizId?.let { "quiz_id = :quizId" },
                status?.let { "status = :status" },
            ).joinToString(" AND ")
            val params = buildMap<String, Any> {
                put("userId", userId)
                quizId?.let { put("quizId", it) }
                status?.let { put("status", it.name) }
            }
            val total = workflowBoundary {
                jdbc.queryForObject("SELECT COUNT(*) FROM quiz_game WHERE $filter", params, Long::class.java)
            } ?: 0L
            if (total == 0L) return@either PagedResult.of(emptyList<UserQuizGame>(), page, 0L)

            val rows = workflowBoundary {
                jdbc.query(
                    // Same order as idx_quiz_game_history, so the page is read from the index.
                    "SELECT $GAME_COLUMNS FROM quiz_game WHERE $filter " +
                        "ORDER BY finished_at DESC, id LIMIT :limit OFFSET :offset",
                    params + mapOf("limit" to page.safeSize, "offset" to page.offset),
                    gameRowMapper,
                )
            }
            val errors = workflowBoundary { loadErrors(rows.map { it.id }) }
            PagedResult.of(rows.map { it.toDomain(errors[it.id].orEmpty()).bind() }, page, total)
        }
    }

    override suspend fun countCompleted(userId: String): Either<WorkflowError, Int> = withContextIO {
        either {
            workflowBoundary {
                jdbc.queryForObject(
                    "SELECT COUNT(*) FROM quiz_game WHERE user_id = :userId AND status = :completed",
                    mapOf("userId" to userId, "completed" to GameStatus.COMPLETED.name),
                    Int::class.java,
                )
            } ?: 0
        }
    }

    override suspend fun findCompletedEndTimes(
        userId: String,
        from: Instant,
        toExclusive: Instant,
    ): Either<WorkflowError, List<Instant>> = withContextIO {
        either {
            workflowBoundary {
                jdbc.query(
                    // The user and the range on finished_at are read from idx_quiz_game_history.
                    "SELECT finished_at FROM quiz_game WHERE user_id = :userId AND status = :completed " +
                        "AND finished_at >= :from AND finished_at < :toExclusive",
                    mapOf(
                        "userId" to userId,
                        "completed" to GameStatus.COMPLETED.name,
                        "from" to from.atUtc(),
                        "toExclusive" to toExclusive.atUtc(),
                    ),
                ) { rs, _ -> rs.getObject("finished_at", OffsetDateTime::class.java).toInstant() }
            }
        }
    }

    /**
     * One transaction for the game, its mistakes and the progression. A failure leaves the
     * transaction block as an exception, which rolls everything back, and only becomes an
     * [Either] outside the block: a `Left` returned from inside it would commit.
     */
    override suspend fun record(game: UserQuizGame): Either<WorkflowError, GameRecording> = withContextIO {
        either {
            val stored = try {
                workflowBoundary { transaction.execute { insertOrFindStored(game) } }
            } catch (failure: TransactionException) {
                raise(ServerError(failure.message ?: "Game transaction failed"))
            }
            when {
                stored == null -> GameRecording.Created(game)
                stored.row.userId != game.userId.value -> GameRecording.IdOwnedByAnotherUser
                else -> GameRecording.AlreadyRecorded(stored.row.toDomain(stored.errors).bind())
            }
        }
    }

    private data class StoredGame(val row: GameRow, val errors: List<ErrorRow>)

    /** Returns null when [game] was inserted, or the game already stored under its id. */
    private fun insertOrFindStored(game: UserQuizGame): StoredGame? {
        // Two requests with the same id: the second insert waits for the first transaction, then
        // changes no row, so neither request fails on the primary key.
        val inserted = jdbc.update(
            "INSERT INTO quiz_game ($GAME_COLUMNS) VALUES (:id, :userId, :quizId, :status, :level, :plantCount, " +
                ":photosPerQuestion, :names, :timeLimitSeconds, :questionCount, :rightAnswerCount, :durationSeconds, " +
                ":startedAt, :finishedAt) ON CONFLICT (id) DO NOTHING",
            MapSqlParameterSource()
                .addValue("id", game.id.value)
                .addValue("userId", game.userId.value)
                .addValue("quizId", game.quizId.value)
                .addValue("status", game.status.name)
                .addValue("level", game.settings.level.name)
                .addValue("plantCount", game.settings.plantCount)
                .addValue("photosPerQuestion", game.settings.photosPerQuestion)
                .addValue("names", game.settings.names.name)
                .addValue("timeLimitSeconds", game.settings.timeLimitSeconds)
                .addValue("questionCount", game.questionCount)
                .addValue("rightAnswerCount", game.rightAnswerCount)
                .addValue("durationSeconds", game.durationSeconds)
                .addValue("startedAt", game.startedAt.atUtc())
                .addValue("finishedAt", game.finishedAt.atUtc()),
        )
        if (inserted == 0) {
            val row = jdbc.query(
                "SELECT $GAME_COLUMNS FROM quiz_game WHERE id = :id",
                mapOf("id" to game.id.value),
                gameRowMapper,
            ).singleOrNull() ?: error("Game ${game.id.value} conflicted on insert but is not stored")
            return StoredGame(row, loadErrors(listOf(row.id))[row.id].orEmpty())
        }

        if (game.errors.isNotEmpty()) {
            jdbc.batchUpdate(
                "INSERT INTO quiz_game_error (game_id, position, correct_taxon_id, reason, answered_taxon_id) " +
                    "VALUES (:gameId, :position, :correctTaxonId, :reason, :answeredTaxonId)",
                game.errors.mapIndexed { position, error ->
                    MapSqlParameterSource()
                        .addValue("gameId", game.id.value)
                        .addValue("position", position)
                        .addValue("correctTaxonId", error.correctTaxonId.value)
                        .addValue("reason", error.reason.name)
                        .addValue("answeredTaxonId", error.answeredTaxonId?.value)
                }.toTypedArray(),
            )
        }

        if (game.status == GameStatus.COMPLETED) {
            // One atomic statement: two completed games recorded at the same time are both counted,
            // and a game sent late does not move the last played time backward.
            jdbc.update(
                "INSERT INTO quiz_progression (id, user_id, quiz_id, times_played, last_played_at) " +
                    "VALUES (:id, :userId, :quizId, 1, :finishedAt) " +
                    "ON CONFLICT (user_id, quiz_id) DO UPDATE SET " +
                    "times_played = quiz_progression.times_played + 1, " +
                    "last_played_at = GREATEST(quiz_progression.last_played_at, EXCLUDED.last_played_at)",
                MapSqlParameterSource()
                    .addValue("id", UserQuizProgressionId.generate().value)
                    .addValue("userId", game.userId.value)
                    .addValue("quizId", game.quizId.value)
                    .addValue("finishedAt", game.finishedAt.atUtc()),
            )
        }
        return null
    }

    private fun loadErrors(gameIds: List<String>): Map<String, List<ErrorRow>> {
        if (gameIds.isEmpty()) return emptyMap()
        return jdbc.query(
            "SELECT game_id, correct_taxon_id, reason, answered_taxon_id FROM quiz_game_error " +
                "WHERE game_id IN (:gameIds) ORDER BY game_id, position",
            mapOf("gameIds" to gameIds),
            errorRowMapper,
        ).groupBy { it.gameId }
    }

    private data class GameRow(
        val id: String,
        val userId: String,
        val quizId: String,
        val status: String,
        val level: String,
        val plantCount: Int,
        val photosPerQuestion: Int,
        val names: String,
        val timeLimitSeconds: Int?,
        val questionCount: Int,
        val rightAnswerCount: Int,
        val durationSeconds: Long,
        val startedAt: Instant,
        val finishedAt: Instant,
    )

    private data class ErrorRow(
        val gameId: String,
        val correctTaxonId: String,
        val reason: String,
        val answeredTaxonId: String?,
    )

    private val gameRowMapper = RowMapper { rs, _ ->
        GameRow(
            id = rs.getString("id"),
            userId = rs.getString("user_id"),
            quizId = rs.getString("quiz_id"),
            status = rs.getString("status"),
            level = rs.getString("level"),
            plantCount = rs.getInt("plant_count"),
            photosPerQuestion = rs.getInt("photos_per_question"),
            names = rs.getString("names"),
            timeLimitSeconds = rs.getObject("time_limit_seconds") as Int?,
            questionCount = rs.getInt("question_count"),
            rightAnswerCount = rs.getInt("right_answer_count"),
            durationSeconds = rs.getLong("duration_seconds"),
            startedAt = rs.getObject("started_at", OffsetDateTime::class.java).toInstant(),
            finishedAt = rs.getObject("finished_at", OffsetDateTime::class.java).toInstant(),
        )
    }

    private val errorRowMapper = RowMapper { rs, _ ->
        ErrorRow(
            gameId = rs.getString("game_id"),
            correctTaxonId = rs.getString("correct_taxon_id"),
            reason = rs.getString("reason"),
            answeredTaxonId = rs.getString("answered_taxon_id"),
        )
    }

    private fun GameRow.toDomain(errors: List<ErrorRow>): Either<WorkflowError, UserQuizGame> =
        either<ValidationErrors, UserQuizGame> {
            UserQuizGame.of(
                id = UserQuizGameId.of(id),
                userId = UserId.of(userId),
                quizId = QuizId.of(quizId),
                status = GameStatus.valueOf(status),
                settings = GameSettings.of(
                    level = GameLevel.valueOf(level),
                    plantCount = plantCount,
                    photosPerQuestion = photosPerQuestion,
                    names = GameNames.valueOf(names),
                    timeLimitSeconds = timeLimitSeconds,
                ),
                questionCount = questionCount,
                rightAnswerCount = rightAnswerCount,
                durationSeconds = durationSeconds,
                startedAt = startedAt,
                finishedAt = finishedAt,
                errors = errors.map {
                    UserQuizGameError.of(it.correctTaxonId, GameErrorReason.valueOf(it.reason), it.answeredTaxonId)
                },
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun Instant.atUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

    private companion object {
        const val GAME_COLUMNS = "id, user_id, quiz_id, status, level, plant_count, photos_per_question, names, " +
            "time_limit_seconds, question_count, right_answer_count, duration_seconds, started_at, finished_at"
    }
}
