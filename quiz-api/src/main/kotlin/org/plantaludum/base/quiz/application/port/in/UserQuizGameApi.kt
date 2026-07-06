package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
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
) : Query

// Events
sealed interface UserQuizGameEvent

data class UserQuizGameRecordedEvent(val game: UserQuizGameDtoOut) : AppEvent(), UserQuizGameEvent

data class UserQuizGameHistoryRetrievedEvent(val games: List<UserQuizGameDtoOut>) : AppEvent(), UserQuizGameEvent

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

interface UserQuizGameApi {
    suspend fun recordUserQuizGame(command: RecordUserQuizGameCommand): Either<ApplicationError, UserQuizGameRecordedEvent>
    suspend fun getUserQuizGameHistory(query: GetUserQuizGameHistoryQuery): Either<ApplicationError, UserQuizGameHistoryRetrievedEvent>
}
