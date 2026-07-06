package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Commands
data class LikeQuizCommand(
    val userId: String,
    val quizId: String,
) : Command

data class UnlikeQuizCommand(
    val userId: String,
    val quizId: String,
) : Command

// Queries
data class GetLikedQuizzesQuery(val userId: String) : Query

// Events
sealed interface UserQuizLikeEvent

data class UserQuizLikedEvent(val like: UserQuizLikeDtoOut) : AppEvent(), UserQuizLikeEvent

data class QuizUnlikedEvent(val userId: String, val quizId: String) : AppEvent(), UserQuizLikeEvent

data class LikedQuizzesRetrievedEvent(val likes: List<UserQuizLikeDtoOut>) : AppEvent(), UserQuizLikeEvent

// Errors
sealed interface UserQuizLikeError : ApplicationError

data class QuizAlreadyLikedError(override val message: String) : UserQuizLikeError, ConflictApplicationError {
    override val code = "QUIZ_ALREADY_LIKED"
    override val metadata: Map<String, String> = emptyMap()
}

data class UserQuizLikeNotFoundError(override val message: String) : UserQuizLikeError, NotFoundApplicationError {
    override val code = "QUIZ_LIKE_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

interface UserQuizLikeApi {
    suspend fun likeQuiz(command: LikeQuizCommand): Either<ApplicationError, UserQuizLikedEvent>
    suspend fun unlikeQuiz(command: UnlikeQuizCommand): Either<ApplicationError, QuizUnlikedEvent>
    suspend fun getLikedQuizzes(query: GetLikedQuizzesQuery): Either<ApplicationError, LikedQuizzesRetrievedEvent>
}
