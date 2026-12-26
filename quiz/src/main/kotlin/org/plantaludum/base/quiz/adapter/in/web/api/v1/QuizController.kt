package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.mappers.toPageDtoOut
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizGamePhotosDtoIn
import org.plantaludum.base.quiz.application.port.`in`.QuizGamePhotosDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizDetailDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizSearchPageDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizDtoIn
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.security.auth.CurrentUser
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.web.ACCEPT_LANGUAGE_DESCRIPTION
import org.plantaludum.common.web.ACCEPT_LANGUAGE_HEADER
import org.plantaludum.common.web.varyByLanguage
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@Tag(name = "quizzes", description = "Create, read, edit and delete quizzes.")
@RestController
class QuizController(
  private val quizApi: QuizApi,
) {

  @Operation(
    operationId = "createQuiz",
    summary = "Create a quiz",
    description = "Registers a user-authored quiz owned by the authenticated user. The language " +
      "of the quiz is the first language of the `Accept-Language` header, region and script " +
      "ignored; without a usable header the quiz has no language. A `language` field in the " +
      "body is ignored.",
  )
  @ApiResponse(
    responseCode = "201",
    description = "The created quiz.",
    content = [Content(schema = Schema(implementation = QuizDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "Invalid quiz payload.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PostMapping(V1QuizPaths.CREATE_QUIZ)
  @PreAuthorize(HasRole.USER)
  suspend fun create(
    @CurrentUser user: AuthenticatedUser,
    @RequestBody dto: CreateQuizDtoIn,
    @Parameter(
      description = "Languages of the author, as a BCP 47 weighted list. The first one becomes the " +
        "language of the quiz. Never causes a 400.",
    )
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String? = null,
  ): ResponseEntity<*> =
    quizApi.createQuiz(
      CreateQuizCommand(
        authorId = user.id,
        quizDto = dto,
        language = LanguagePreference.fromAcceptLanguage(acceptLanguage).requested.firstOrNull(),
      ),
    )
      .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.quizDto) })

  @Operation(
    operationId = "updateQuiz",
    summary = "Edit a quiz",
    description = "Replaces the name, the visibility and the species of a quiz. Only its author, with " +
      "the USER role, can edit it. The body replaces the whole list of species: a species or a " +
      "pinned observation left out of the body is removed from the quiz. The id, the author, the " +
      "type, the language and the creation time never change, and body fields other than the three " +
      "above are ignored. The rules of the creation apply to the body, after the check of the " +
      "caller. When two edits overlap, the last one wins. The answer is a single quiz: no " +
      "pagination and no order apply.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The edited quiz, its species in the order of the body.",
    content = [Content(schema = Schema(implementation = QuizDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "Invalid quiz payload. The quiz is unchanged.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "401",
    description = "No valid token.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "403",
    description = "The caller has no USER role, or can read the quiz but is not its author. An official or a " +
      "system-generated quiz has no author who can change it. The quiz is unchanged.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "QUIZ_NOT_FOUND: no quiz with this id, or the quiz is not visible to the caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "500",
    description = "The visibility of the quiz could not be decided (for example, friends could not be resolved).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PutMapping(V1QuizPaths.UPDATE_QUIZ)
  @PreAuthorize(HasRole.USER)
  suspend fun update(
    @CurrentUser user: AuthenticatedUser,
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
    @RequestBody dto: UpdateQuizDtoIn,
  ): ResponseEntity<*> =
    quizApi.updateQuiz(UpdateQuizCommand(quizId = id, callerId = user.id, quizDto = dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.quizDto) })

  @Operation(
    operationId = "deleteQuiz",
    summary = "Delete a quiz",
    description = "Deletes a quiz for good, with its species, the likes of every user on it and the " +
      "progressions of every player on it. The recorded games are kept, without the name of the " +
      "quiz. Only the author of the quiz, with the USER role, can delete it. No pagination and no " +
      "order apply.",
  )
  @ApiResponse(responseCode = "204", description = "The quiz is deleted.", content = [Content()])
  @ApiResponse(
    responseCode = "401",
    description = "No valid token.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "403",
    description = "The caller has no USER role, or can read the quiz but is not its author. An official or a " +
      "system-generated quiz has no author who can change it. The quiz is unchanged.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "QUIZ_NOT_FOUND: no quiz with this id, or the quiz is not visible to the caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "500",
    description = "The visibility of the quiz could not be decided (for example, friends could not be resolved).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @DeleteMapping(V1QuizPaths.DELETE_QUIZ)
  @PreAuthorize(HasRole.USER)
  suspend fun delete(
    @CurrentUser user: AuthenticatedUser,
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
  ): ResponseEntity<*> =
    quizApi.deleteQuiz(DeleteQuizCommand(quizId = id, callerId = user.id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Unit>() })

  @Operation(
    operationId = "getQuiz",
    summary = "Get a quiz by id",
    description = "Returns a single quiz with its species, if the caller may read it: GLOBAL and " +
      "official quizzes, the caller's own quizzes, FRIEND quizzes of an accepted friend and " +
      "system-generated quizzes assigned to the caller. Requires authentication; the public " +
      "read of a quiz is getQuizDetail.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The requested quiz.",
    content = [Content(schema = Schema(implementation = QuizDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "No quiz with this id, or the quiz is not visible to the caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1QuizPaths.GET_QUIZ)
  suspend fun getById(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
  ): ResponseEntity<*> =
    quizApi.getQuizWithId(GetQuizWithIdQuery(id, callerId = user?.id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.quizDto) })

  @Operation(
    operationId = "getQuizDetail",
    summary = "Get the detail of a quiz",
    description = "Public read of the detail of a quiz: the quiz, its author name, and per " +
      "species its names and up to three observations, each with one reusable image, the date, " +
      "the local time, the country code, the place name and the publishing institution. " +
      "Bounded by visibility: GLOBAL and official quizzes for anyone, plus, for a signed-in " +
      "caller, their own quizzes, FRIEND quizzes of an accepted friend and system-generated " +
      "quizzes assigned to them. A species whose images are still being fetched is PENDING: " +
      "call again a few seconds later.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The quiz detail.",
    content = [Content(schema = Schema(implementation = QuizDetailDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "No quiz with this id, or the quiz is not visible to the caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "500",
    description = "The visibility of the quiz could not be decided (for example, friends could not be resolved).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1QuizPaths.GET_QUIZ_DETAIL)
  suspend fun getDetail(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
    @Parameter(description = ACCEPT_LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
  ): ResponseEntity<*> =
    quizApi.getQuizDetail(
      GetQuizDetailQuery(id, callerId = user?.id, language = LanguagePreference.fromAcceptLanguage(acceptLanguage)),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.detail) })

  @Operation(
    operationId = "getQuizGamePhotos",
    summary = "Get the photos of a game on a quiz",
    description = "Random photos for one game: for each species of the quiz, up to photosPerSpecies " +
      "stored photos, one per observation, each with its credit and its licence. The photos listed in " +
      "`seen` are served last, the oldest seen first. Public, under the read rule of getQuizDetail. " +
      "A POST because the seen ids do not fit in a URL: the request writes nothing, stores nothing " +
      "about the caller and never asks GBIF.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The photos, one entry per species of the quiz.",
    content = [Content(schema = Schema(implementation = QuizGamePhotosDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "INVALID_GAME_PHOTOS_REQUEST: photosPerSpecies outside 1 to 6, or more than 500 seen ids for one species.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "No quiz with this id, or the quiz is not visible to the caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "500",
    description = "The visibility of the quiz could not be decided (for example, friends could not be resolved).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PostMapping(V1QuizPaths.GET_QUIZ_GAME_PHOTOS)
  suspend fun getGamePhotos(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
    @RequestBody request: QuizGamePhotosDtoIn,
  ): ResponseEntity<*> =
    quizApi.getQuizGamePhotos(
      GetQuizGamePhotosQuery(id, callerId = user?.id, photosPerSpecies = request.photosPerSpecies, seen = request.seen),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.photos) })

  @Operation(
    operationId = "searchQuizzes",
    summary = "Search quizzes",
    description = "Filters quizzes by name (word-based full-text search), visibility, type " +
      "(USER_REGISTERED/EDITORIAL/SYSTEM_GENERATED), author, species and creation date, with " +
      "whitelisted sorting (including POPULARITY and PLANT_COUNT) and offset pagination. Results " +
      "are bounded by visibility: GLOBAL to anyone, plus the caller's own quizzes and " +
      "FRIEND-visible quizzes of the caller's friends. Without `sort`, `liked=true` uses LIKED_AT DESC, " +
      "a name search is ranked by relevance and any other search uses CREATED_AT DESC.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "A page of matching quizzes.",
    content = [Content(schema = Schema(implementation = QuizSearchPageDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "`sort=LIKED_AT` without `liked=true`.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "401",
    description = "`liked=true` or `sort=LIKED_AT` without an authenticated caller.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1QuizPaths.SEARCH_QUIZZES)
  suspend fun search(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(
      description = "Word-based full-text match on the quiz title or author username (prefixes, " +
        "accent- and case-insensitive; every word must match within the title, or within the " +
        "username); ranked by relevance, title matches first, unless `sort` is given. Official " +
        "quizzes have no author name.",
    )
    @RequestParam(required = false) name: String?,
    @Parameter(description = "Exact visibility filter (GLOBAL/UNLISTED/FRIEND/PRIVATE); still authz-bounded.")
    @RequestParam(required = false) visibility: String?,
    @Parameter(
      description = "Quiz type filter. USER_REGISTERED: created by a player (community). " +
        "EDITORIAL: official Plantaludum quiz, always GLOBAL. " +
        "SYSTEM_GENERATED: personal quiz generated for one user, never listed.",
    )
    @RequestParam(required = false) type: QuizType?,
    @Parameter(description = "Filter by author user id.")
    @RequestParam(required = false) author: String?,
    @Parameter(description = "Only quizzes containing this taxon id.")
    @RequestParam(required = false) taxonId: String?,
    @Parameter(description = "Only quizzes created at or after this timestamp.")
    @RequestParam(required = false) createdAfter: LocalDateTime?,
    @Parameter(description = "Only quizzes created at or before this timestamp.")
    @RequestParam(required = false) createdBefore: LocalDateTime?,
    @Parameter(
      description = "Sort field. Absent: LIKED_AT with `liked=true`, relevance when `name` is given, " +
        "otherwise CREATED_AT. POPULARITY = completed games; PLANT_COUNT = distinct species; " +
        "LIKED_AT = when the caller liked the quiz, only with `liked=true`. " +
        "Ties: created_at in the same direction, then id ascending.",
    )
    @RequestParam(required = false) sort: QuizSortField?,
    @Parameter(
      description = "Sort direction, applied to an explicit `sort` only; normalized to DESC when " +
        "`sort` is absent (the default order is fixed).",
    )
    @RequestParam(required = false, defaultValue = "DESC") direction: SortDirection,
    @Parameter(description = "Zero-based page index.")
    @RequestParam(required = false, defaultValue = "0") page: Int,
    @Parameter(description = "Page size (clamped to 100).")
    @RequestParam(required = false, defaultValue = "20") size: Int,
    @Parameter(description = "Attach one cached preview image per taxon (cache-only, best-effort, no GBIF fetch).")
    @RequestParam(required = false, defaultValue = "false") includeTaxonPreview: Boolean,
    @Parameter(description = "Attach taxon details per species (best-effort; unregistered taxa are skipped).")
    @RequestParam(required = false, defaultValue = "false") includeTaxon: Boolean,
    @Parameter(
      description = "Attach the author's username (`authorName`) to each quiz. Default false. " +
        "Only community (USER_REGISTERED) quizzes whose author is known get a name; it stays null " +
        "for official and system quizzes and for unknown authors.",
    )
    @RequestParam(required = false, defaultValue = "false") includeAuthor: Boolean = false,
    @Parameter(
      description = "Only the quizzes the caller has liked, still bounded by visibility. Requires an " +
        "authenticated caller (401 otherwise). Default false.",
    )
    @RequestParam(required = false, defaultValue = "false") liked: Boolean = false,
    @Parameter(description = ACCEPT_LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String? = null,
  ): ResponseEntity<*> {
    // Identity is checked first: an anonymous `sort=LIKED_AT` without `liked` gets 401, not 400.
    if ((liked || sort == QuizSortField.LIKED_AT) && user == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .body(ApplicationError.Unauthorized(message = "Liked quizzes require an authenticated caller"))
    }
    if (sort == QuizSortField.LIKED_AT && !liked) {
      return ResponseEntity.badRequest()
        .body(ApplicationError.Validation(message = "sort=LIKED_AT requires liked=true"))
    }
    return quizApi.searchQuizzes(
      SearchQuizzesQuery(
        callerId = user?.id, name = name, visibility = visibility, type = type,
        authorId = author, taxonId = taxonId, createdAfter = createdAfter,
        createdBefore = createdBefore, sort = sort, direction = direction,
        page = PageQuery(page = page, size = size), includeTaxonPreview = includeTaxonPreview,
        includeTaxon = includeTaxon, includeAuthor = includeAuthor, liked = liked,
        language = LanguagePreference.fromAcceptLanguage(acceptLanguage),
      ),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.result.toPageDtoOut()) })
  }
}
