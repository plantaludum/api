package org.plantaludum.base.quiz.application.port.`in`

import java.time.LocalDateTime

/** The terminal state a recorded game ended in (mirrors the domain's GameStatus). */
enum class GameStatusDto {
    COMPLETED,
    ABANDONED,
}

// In
data class RecordUserQuizGameDtoIn(
    val quizId: String,
    val status: GameStatusDto,
    val score: Long,
    val durationSeconds: Long,
    val startedAt: LocalDateTime,
    val finishedAt: LocalDateTime,
    // The species answered wrong during the game (empty for a flawless run).
    val errors: List<UserQuizGameErrorDtoIn> = emptyList(),
)

data class UserQuizGameErrorDtoIn(
    val correctTaxonId: Long,
    val answeredTaxonId: Long,
)

// Out
data class UserQuizGameDtoOut(
    val id: String,
    val userId: String,
    val quizId: String,
    val status: GameStatusDto,
    val score: Long,
    val durationSeconds: Long,
    val startedAt: LocalDateTime,
    val finishedAt: LocalDateTime,
    val errors: List<UserQuizGameErrorDtoOut>,
)

data class UserQuizGameErrorDtoOut(
    val correctTaxonId: Long,
    val answeredTaxonId: Long,
)
