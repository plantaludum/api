package org.plantaludum.base.quiz.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

/** The terminal state a recorded game ended in (mirrors the domain's GameStatus). */
@Schema(description = "The terminal state a recorded quiz game ended in.")
enum class GameStatusDto {
    COMPLETED,
    ABANDONED,
}

// In
@Schema(description = "Request body to record a played quiz game.")
data class RecordUserQuizGameDtoIn(
    @get:Schema(description = "Id of the quiz that was played.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val quizId: String,
    val status: GameStatusDto,
    @get:Schema(description = "Final score.", example = "42")
    val score: Long,
    @get:Schema(description = "Play duration in seconds.", example = "180")
    val durationSeconds: Long,
    @get:Schema(description = "When the game started.")
    val startedAt: LocalDateTime,
    @get:Schema(description = "When the game finished.")
    val finishedAt: LocalDateTime,
    @get:Schema(description = "Species answered wrong during the game; empty for a flawless run.")
    val errors: List<UserQuizGameErrorDtoIn> = emptyList(),
)

@Schema(description = "A wrong answer: the species shown versus the one the player picked.")
data class UserQuizGameErrorDtoIn(
    @get:Schema(description = "Catalogue of Life id of the correct species.", example = "3W7ZK")
    val correctTaxonId: String,
    @get:Schema(description = "Catalogue of Life id the player answered instead.", example = "6Z5L7")
    val answeredTaxonId: String,
)

// Out
@Schema(description = "A recorded quiz game.")
data class UserQuizGameDtoOut(
    @get:Schema(description = "Unique game id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Id of the player.")
    val userId: String,
    @get:Schema(description = "Id of the quiz that was played.")
    val quizId: String,
    val status: GameStatusDto,
    @get:Schema(description = "Final score.", example = "42")
    val score: Long,
    @get:Schema(description = "Play duration in seconds.", example = "180")
    val durationSeconds: Long,
    @get:Schema(description = "When the game started.")
    val startedAt: LocalDateTime,
    @get:Schema(description = "When the game finished.")
    val finishedAt: LocalDateTime,
    val errors: List<UserQuizGameErrorDtoOut>,
)

@Schema(description = "A wrong answer: the species shown versus the one the player picked.")
data class UserQuizGameErrorDtoOut(
    @get:Schema(description = "Catalogue of Life id of the correct species.", example = "3W7ZK")
    val correctTaxonId: String,
    @get:Schema(description = "Catalogue of Life id the player answered instead.", example = "6Z5L7")
    val answeredTaxonId: String,
)