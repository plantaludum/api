package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

// Queries
data class GetUserQuizProgressionQuery(
    val userId: String,
    // When set, restrict to a single quiz.
    val quizId: String? = null,
) : Query

// Events
sealed interface UserQuizProgressionEvent

/**
 * Emitted internally when a COMPLETED game updates a user's progression. Not exposed on
 * [UserQuizProgressionApi]; it drives the progression output port from within the quiz module.
 */
data class UserQuizProgressionUpdatedEvent(val progression: UserQuizProgressionDtoOut) : AppEvent(), UserQuizProgressionEvent

data class UserQuizProgressionListRetrievedEvent(val progressions: List<UserQuizProgressionDtoOut>) :
    AppEvent(), UserQuizProgressionEvent

interface UserQuizProgressionApi {
    suspend fun getUserQuizProgression(query: GetUserQuizProgressionQuery): Either<ApplicationError, UserQuizProgressionListRetrievedEvent>
}
