package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query
import java.time.LocalDateTime

// Inputs
data class GetQuizWithIdQuery(val quizId: String) : Query

data class CreateQuizCommand(
    val authorId: String,
    val quizDto: CreateQuizDtoIn,
) : Command

/** Whitelisted sortable fields for quiz search (maps to a column in the adapter). */
enum class QuizSortField { NAME, CREATED_AT }

/**
 * Advanced quiz search. All filter fields are optional and combined with AND. Results are always
 * bounded by visibility authorization in the adapter: GLOBAL to anyone, plus the caller's own
 * quizzes and FRIEND-visible quizzes of the caller's friends. [callerId] is null for anonymous
 * callers (who then see only GLOBAL quizzes).
 */
data class SearchQuizzesQuery(
    val callerId: String?,
    val name: String? = null,
    val visibility: String? = null,
    val type: QuizType? = null,
    val authorId: String? = null,
    val taxonId: Long? = null,
    val createdAfter: LocalDateTime? = null,
    val createdBefore: LocalDateTime? = null,
    val sort: QuizSortField = QuizSortField.CREATED_AT,
    val direction: SortDirection = SortDirection.DESC,
    val page: PageQuery = PageQuery(),
    /** When true, decorate each species with one cache-only preview image (best-effort, no GBIF). */
    val includeTaxonPreview: Boolean = false,
    /** When true, decorate each species with its taxon details (best-effort; unregistered taxa are skipped). */
    val includeTaxon: Boolean = false,
) : Query

// Events
sealed interface QuizEvent

data class QuizCreatedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

data class QuizRetrievedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

data class QuizzesSearchedEvent(
    val result: PagedResult<QuizDtoOut>,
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
    suspend fun searchQuizzes(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent>
}
