package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Commands
data class RecordUserQuizGameCommand(
    val userId: String,
    val game: RecordUserQuizGameDtoIn,
) : Command

// Queries
data class GetUserQuizGameHistoryQuery(
    val userId: String,
    // When set, restrict the history to a single quiz.
    val quizId: String? = null,
    // When set, restrict the history to the games that ended in this status.
    val status: GameStatusDto? = null,
    val page: PageQuery = PageQuery(),
) : Query

// Events
sealed interface UserQuizGameEvent

/**
 * [created] is false when the id of the game was already recorded by the same user: [game] is then
 * the game first recorded, and nothing was written.
 */
data class UserQuizGameRecordedEvent(val game: UserQuizGameDtoOut, val created: Boolean = true) : AppEvent(), UserQuizGameEvent

data class UserQuizGameHistoryRetrievedEvent(val games: PagedResult<UserQuizGameHistoryItemDtoOut>) : AppEvent(), UserQuizGameEvent

// Errors
sealed interface UserQuizGameError : ApplicationError

data class InvalidGameError(override val message: String) : UserQuizGameError, ValidationApplicationError {
    override val code = "INVALID_GAME"
    override val metadata: Map<String, String> = emptyMap()
}

data class InvalidGameErrorsError(override val message: String) : UserQuizGameError, ValidationApplicationError {
    override val code = "INVALID_GAME_ERRORS"
    override val metadata: Map<String, String> = emptyMap()
}

data class UnknownQuizSpeciesError(override val message: String) : UserQuizGameError, ValidationApplicationError {
    override val code = "UNKNOWN_QUIZ_SPECIES"
    override val metadata: Map<String, String> = emptyMap()
}

data class GameIdConflictError(override val message: String) : UserQuizGameError, ConflictApplicationError {
    override val code = "GAME_ID_CONFLICT"
    override val metadata: Map<String, String> = emptyMap()
}

interface UserQuizGameApi {
    suspend fun recordUserQuizGame(command: RecordUserQuizGameCommand): Either<ApplicationError, UserQuizGameRecordedEvent>
    suspend fun getUserQuizGameHistory(query: GetUserQuizGameHistoryQuery): Either<ApplicationError, UserQuizGameHistoryRetrievedEvent>
}
