package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Inputs
data class GetQuizWithIdQuery(val quizId: String) : Query

data class CreateQuizCommand(
    val authorId: String,
    val quizDto: CreateQuizDtoIn,
) : Command

// Events
sealed interface QuizEvent

data class QuizCreatedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

data class QuizRetrievedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

// Errors
sealed interface QuizError : ApplicationError

data class QuizNotFoundError(
    override val message: String,
) : QuizError, NotFoundApplicationError {
    override val code = "QUIZ_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

interface QuizApi {
    suspend fun getQuizWithId(query: GetQuizWithIdQuery): Either<ApplicationError, QuizRetrievedEvent>
    suspend fun createQuiz(command: CreateQuizCommand): Either<ApplicationError, QuizCreatedEvent>
}
