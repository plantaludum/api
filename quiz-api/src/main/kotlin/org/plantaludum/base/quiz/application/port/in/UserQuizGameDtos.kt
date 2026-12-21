package org.plantaludum.base.quiz.application.port.`in`

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import java.time.Instant

/** The terminal state a recorded game ended in (mirrors the domain's GameStatus). */
@Schema(description = "The terminal state a recorded quiz game ended in.")
enum class GameStatusDto {
    COMPLETED,
    ABANDONED,
}

@Schema(description = "The level of a game. CUSTOM stands for advanced settings.")
enum class GameLevelDto {
    DISCOVERY,
    INTERMEDIATE,
    EXPERT,
    CUSTOM,
}

@Schema(description = "The names of the plants shown in the answers of a game.")
enum class GameNamesDto {
    BOTH,
    COMMON,
    SCIENTIFIC,
}

@Schema(description = "Why a question was not found.")
enum class GameErrorReasonDto {
    WRONG_ANSWER,
    SKIPPED,
    TIME_UP,
}

@Schema(description = "The settings a game was played with.")
data class GameSettingsDto(
    val level: GameLevelDto,
    @get:Schema(description = "Number of plants really played: 4 at least, and at most the species of the quiz.", example = "8")
    val plantCount: Int,
    @get:Schema(description = "Photos shown per question, from 1 to 3.", example = "2")
    val photosPerQuestion: Int,
    val names: GameNamesDto,
    @get:Schema(description = "Time limit per question in seconds; null without a limit.", nullable = true, example = "20")
    val timeLimitSeconds: Int? = null,
)

// In
@Schema(description = "Request body to record a played quiz game.")
data class RecordUserQuizGameDtoIn(
    @get:Schema(
        description = "Id of the game, a UUID chosen by the client. Sending the same id again records nothing new.",
        example = "5f0c1f0e-3d0a-4c58-9c55-0d8a7c0f6f11",
    )
    val id: String,
    @get:Schema(description = "Id of the quiz that was played.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val quizId: String,
    val status: GameStatusDto,
    val settings: GameSettingsDto,
    @get:Schema(description = "Number of questions of the game, at most two per plant played.", example = "16")
    val questionCount: Int,
    @get:Schema(description = "Number of right answers.", example = "13")
    val rightAnswerCount: Int,
    @get:Schema(description = "Play duration in seconds.", example = "180")
    val durationSeconds: Long,
    @get:Schema(description = "When the game started, as an instant in UTC.", example = "2026-07-06T10:00:00Z")
    val startedAt: Instant,
    @get:Schema(description = "When the game finished, as an instant in UTC.", example = "2026-07-06T10:03:00Z")
    val finishedAt: Instant,
    // The HTTP message converter does not apply Kotlin default values: without this, a body that
    // omits the list is refused instead of being read as a flawless game.
    @param:JsonSetter(nulls = Nulls.AS_EMPTY)
    @get:Schema(description = "Questions not found, in the order of the game. Optional: empty by default, for a flawless game.")
    val errors: List<UserQuizGameErrorDtoIn> = emptyList(),
)

@Schema(description = "A question not found: the species shown, why it was missed and, for a wrong answer, the taxon answered.")
data class UserQuizGameErrorDtoIn(
    @get:Schema(description = "Catalogue of Life id of the correct species.", example = "3W7ZK")
    val correctTaxonId: String,
    val reason: GameErrorReasonDto,
    @get:Schema(
        description = "Catalogue of Life id the player answered. Required for WRONG_ANSWER, refused for the other reasons.",
        nullable = true,
        example = "6Z5L7",
    )
    val answeredTaxonId: String? = null,
)

// Out
@Schema(description = "A recorded quiz game.")
data class UserQuizGameDtoOut(
    @get:Schema(description = "Id of the game, as chosen by the client.", example = "5f0c1f0e-3d0a-4c58-9c55-0d8a7c0f6f11")
    val id: String,
    @get:Schema(description = "Id of the player.")
    val userId: String,
    @get:Schema(description = "Id of the quiz that was played.")
    val quizId: String,
    val status: GameStatusDto,
    val settings: GameSettingsDto,
    @get:Schema(description = "Number of questions of the game.", example = "16")
    val questionCount: Int,
    @get:Schema(description = "Number of right answers.", example = "13")
    val rightAnswerCount: Int,
    @get:Schema(description = "Play duration in seconds.", example = "180")
    val durationSeconds: Long,
    @get:Schema(description = "When the game started, as an instant in UTC.")
    val startedAt: Instant,
    @get:Schema(description = "When the game finished, as an instant in UTC.")
    val finishedAt: Instant,
    @get:Schema(description = "Questions not found, in the order of the game.")
    val errors: List<UserQuizGameErrorDtoOut>,
)

@Schema(description = "A question not found: the species shown, why it was missed and, for a wrong answer, the taxon answered.")
data class UserQuizGameErrorDtoOut(
    @get:Schema(description = "Catalogue of Life id of the correct species.", example = "3W7ZK")
    val correctTaxonId: String,
    val reason: GameErrorReasonDto,
    @get:Schema(description = "Catalogue of Life id the player answered; null unless the reason is WRONG_ANSWER.", nullable = true)
    val answeredTaxonId: String?,
)

@Schema(description = "A game of the history, with the name and a photo of its quiz when the caller can still read it.")
data class UserQuizGameHistoryItemDtoOut(
    @get:Schema(description = "Id of the game, as chosen by the client.", example = "5f0c1f0e-3d0a-4c58-9c55-0d8a7c0f6f11")
    val id: String,
    @get:Schema(description = "Id of the player.")
    val userId: String,
    @get:Schema(description = "Id of the quiz that was played.")
    val quizId: String,
    val status: GameStatusDto,
    val settings: GameSettingsDto,
    @get:Schema(description = "Number of questions of the game.", example = "16")
    val questionCount: Int,
    @get:Schema(description = "Number of right answers.", example = "13")
    val rightAnswerCount: Int,
    @get:Schema(description = "Play duration in seconds.", example = "180")
    val durationSeconds: Long,
    @get:Schema(description = "When the game started, as an instant in UTC.")
    val startedAt: Instant,
    @get:Schema(description = "When the game finished, as an instant in UTC.")
    val finishedAt: Instant,
    @get:Schema(description = "Questions not found, in the order of the game.")
    val errors: List<UserQuizGameErrorDtoOut>,
    @get:Schema(description = "Name of the quiz; null when the caller can no longer read the quiz.", nullable = true)
    val quizName: String?,
    @get:Schema(
        description = "One stored displayable photo of a plant of the quiz, with its credit; null when there is " +
            "none or when the caller can no longer read the quiz.",
        nullable = true,
    )
    val quizPhoto: MediaDtoOut?,
)

/**
 * Concrete page envelope returned by `GET /api/v1/quiz-games`. It mirrors the runtime's
 * `PagedResult` field for field, like `QuizSearchPageDtoOut`, so that the published OpenAPI and the
 * generated SDK describe the page actually served.
 */
@Schema(description = "A page of recorded games; `totalPages` derives from `totalElements` and `size`.")
data class UserQuizGameHistoryPageDtoOut(
    @get:Schema(description = "Games of this page, the latest end time first, then by id.")
    val items: List<UserQuizGameHistoryItemDtoOut>,
    @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
    val page: Int,
    @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "20")
    val size: Int,
    @get:Schema(description = "Number of games matching the filter, across all pages.", example = "25")
    val totalElements: Long,
    @get:Schema(description = "Number of pages for this size; 0 when `size` is 0.", example = "2")
    val totalPages: Int,
)
