package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query
import java.time.LocalDateTime

// Inputs
/**
 * [callerId] is the authenticated caller, or null for an anonymous one. The default is the most
 * restrictive case: an anonymous caller only reads GLOBAL and editorial quizzes.
 */
data class GetQuizWithIdQuery(val quizId: String, val callerId: String? = null) : Query

/** Same visibility rule and same 404 as [GetQuizWithIdQuery]; [callerId] is null for an anonymous caller. */
data class GetQuizDetailQuery(
    val quizId: String,
    val callerId: String?,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
) : Query

/**
 * The photos of one game on a quiz, under the visibility rule and the 404 of [GetQuizWithIdQuery].
 * [seen] lists, per species, the photos the player has already seen, from the oldest to the latest.
 */
data class GetQuizGamePhotosQuery(
    val quizId: String,
    val callerId: String?,
    val photosPerSpecies: Int,
    val seen: List<SeenPhotosDtoIn> = emptyList(),
) : Query

data class CreateQuizCommand(
    val authorId: String,
    val quizDto: CreateQuizDtoIn,
    /** ISO 639-3 code of the language of the quiz name, or null when it is not known. */
    val language: String? = null,
) : Command

/** Replaces the name, the visibility and the species of a quiz that [callerId] authored. */
data class UpdateQuizCommand(
    val quizId: String,
    val callerId: String,
    val quizDto: UpdateQuizDtoIn,
) : Command

/** Deletes for good a quiz that [callerId] authored. */
data class DeleteQuizCommand(val quizId: String, val callerId: String) : Command

/**
 * Whitelisted sortable fields for quiz search.
 *
 * `NAME` and `CREATED_AT` sort a column; `POPULARITY` (completed games) and `PLANT_COUNT`
 * (distinct species) are aggregates computed by the native SQL branch. `LIKED_AT` orders by the
 * time the caller liked each quiz, so it is only accepted together with `liked = true`.
 */
@Schema(
    description = "Sort field. Absent: relevance when `name` is given, otherwise CREATED_AT. " +
        "POPULARITY = completed games; PLANT_COUNT = distinct species. " +
        "LIKED_AT = when the caller liked the quiz, only with `liked=true` (its default order). " +
        "Ties: created_at in the same direction, then id ascending.",
)
enum class QuizSortField { NAME, CREATED_AT, POPULARITY, PLANT_COUNT, LIKED_AT }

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
    val taxonId: String? = null,
    val createdAfter: LocalDateTime? = null,
    val createdBefore: LocalDateTime? = null,
    /**
     * Explicit sort field, or null to keep the default order: relevance when [name] is given,
     * otherwise `CREATED_AT DESC`. Nullable (no default value) so an explicit sort stays
     * distinguishable from the historical behaviour.
     */
    val sort: QuizSortField? = null,
    val direction: SortDirection = SortDirection.DESC,
    val page: PageQuery = PageQuery(),
    /** When true, decorate each species with one cache-only preview image (best-effort, no GBIF). */
    val includeTaxonPreview: Boolean = false,
    /** When true, decorate each species with its taxon details (best-effort; unregistered taxa are skipped). */
    val includeTaxon: Boolean = false,
    /**
     * When true, each USER_REGISTERED quiz carries its author's username ([QuizDtoOut.authorName]),
     * resolved in one batch per page from the profile mirror (best-effort). When false the mirror is
     * not read at all.
     */
    val includeAuthor: Boolean = false,
    /**
     * When true, only the quizzes that [callerId] has liked, still bounded by visibility. It needs
     * an identity: with a null [callerId] the search returns an empty page.
     */
    val liked: Boolean = false,
    /** Languages of the vernacular names attached with [includeTaxon]. */
    val language: LanguagePreference = LanguagePreference.DEFAULT,
    /**
     * When set, the results are ordered by language rank ahead of [sort]: first the quizzes whose
     * language is one of these ISO 639-3 codes, then the quizzes in English, then every other
     * quiz. An empty list ranks English first. Null, the default, leaves the order to [sort].
     */
    val languageRanking: List<String>? = null,
) : Query

// Events
sealed interface QuizEvent

data class QuizCreatedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

/**
 * [addedTaxonIds] are the distinct species of the edited quiz that it did not hold before.
 * [speciesChanged] tells whether the set of species differs; a new order alone does not count.
 */
data class QuizUpdatedEvent(
    val quizDto: QuizDtoOut,
    val addedTaxonIds: List<String>,
    val speciesChanged: Boolean,
) : AppEvent(), QuizEvent

data class QuizDeletedEvent(
    val quizId: String,
) : AppEvent(), QuizEvent

data class QuizRetrievedEvent(
    val quizDto: QuizDtoOut,
) : AppEvent(), QuizEvent

data class QuizDetailRetrievedEvent(
    val detail: QuizDetailDtoOut,
) : AppEvent(), QuizEvent

data class QuizGamePhotosDrawnEvent(
    val photos: QuizGamePhotosDtoOut,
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

data class InvalidGamePhotosRequestError(
    override val message: String,
) : QuizError, ValidationApplicationError {
    override val code = "INVALID_GAME_PHOTOS_REQUEST"
    override val metadata: Map<String, String> = emptyMap()
}

interface QuizApi {
    suspend fun getQuizWithId(query: GetQuizWithIdQuery): Either<ApplicationError, QuizRetrievedEvent>
    suspend fun createQuiz(command: CreateQuizCommand): Either<ApplicationError, QuizCreatedEvent>

    /**
     * Edits a quiz of the caller. A quiz the caller cannot read answers as an unknown id, and a
     * readable quiz of someone else is forbidden; both are decided before the payload is validated.
     */
    suspend fun updateQuiz(command: UpdateQuizCommand): Either<ApplicationError, QuizUpdatedEvent>

    /** Deletes a quiz of the caller, with the access rule of [updateQuiz]. The recorded games are kept. */
    suspend fun deleteQuiz(command: DeleteQuizCommand): Either<ApplicationError, QuizDeletedEvent>

    suspend fun searchQuizzes(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent>

    /**
     * The quiz detail: the quiz with, per species, its names and up to three observations to
     * show. May fetch the media of a registered species from GBIF, bounded in time.
     */
    suspend fun getQuizDetail(query: GetQuizDetailQuery): Either<ApplicationError, QuizDetailRetrievedEvent>

    /**
     * Random photos for one game on a quiz, those the player has not seen first. Reads the stored
     * photos only: it never asks GBIF and stores nothing about the player.
     */
    suspend fun getQuizGamePhotos(query: GetQuizGamePhotosQuery): Either<ApplicationError, QuizGamePhotosDrawnEvent>
}
