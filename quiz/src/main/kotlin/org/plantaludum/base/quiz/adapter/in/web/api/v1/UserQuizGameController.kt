package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameHistoryPageDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.DEFAULT_PAGE_SIZE
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "quiz-games", description = "Recording and reading the authenticated user's played quiz games.")
@RestController
@PreAuthorize(HasRole.USER)
class UserQuizGameController(
    private val quizGameApi: UserQuizGameApi,
) {

    @Operation(
        operationId = "recordQuizGame",
        summary = "Record a played quiz game",
        description = "Records a completed or abandoned game of the authenticated user, under the game id " +
            "chosen by the client. Sending the same id again records nothing and answers 200 with the game " +
            "first recorded. A game has no score.",
    )
    @ApiResponse(
        responseCode = "201",
        description = "The game was recorded.",
        content = [Content(schema = Schema(implementation = UserQuizGameDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "200",
        description = "This user already recorded this game id: the game first recorded, unchanged.",
        content = [Content(schema = Schema(implementation = UserQuizGameDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid game: INVALID_GAME, INVALID_GAME_ERRORS or UNKNOWN_QUIZ_SPECIES.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No quiz has this id (QUIZ_NOT_FOUND).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "Another user already recorded this game id (GAME_ID_CONFLICT).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1QuizPaths.RECORD_GAME)
    suspend fun record(@CurrentUser user: AuthenticatedUser, @RequestBody dto: RecordUserQuizGameDtoIn): ResponseEntity<*> =
        quizGameApi.recordUserQuizGame(RecordUserQuizGameCommand(userId = user.id, game = dto))
            .fold(
                { it.toErrorResponse() },
                { ResponseEntity.status(if (it.created) HttpStatus.CREATED else HttpStatus.OK).body(it.game) },
            )

    @Operation(
        operationId = "getQuizGameHistory",
        summary = "List played quiz games",
        description = "Returns a page of the authenticated user's games, completed and abandoned, the latest " +
            "end time first, then by id. `status` restricts the page and its totals to the games that ended " +
            "in one status, and combines with `quizId`. Each game carries the name and a photo of its quiz " +
            "when the user can still read it.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "A page of the user's recorded games.",
        content = [Content(schema = Schema(implementation = UserQuizGameHistoryPageDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "`status` is neither COMPLETED nor ABANDONED.",
        content = [Content()],
    )
    @GetMapping(V1QuizPaths.GET_GAMES)
    suspend fun history(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "When set, restrict the history to this quiz.")
        @RequestParam(required = false) quizId: String?,
        @Parameter(description = "When set, restrict the history to the games that ended in this status.")
        @RequestParam(required = false) status: GameStatusDto?,
        @Parameter(description = "Zero-based page index.")
        @RequestParam(defaultValue = "0") page: Int,
        @Parameter(description = "Page size, clamped to 1..100.")
        @RequestParam(defaultValue = "$DEFAULT_PAGE_SIZE") size: Int,
    ): ResponseEntity<*> =
        quizGameApi.getUserQuizGameHistory(
            GetUserQuizGameHistoryQuery(userId = user.id, quizId = quizId, status = status, page = PageQuery(page, size)),
        ).fold(
            { it.toErrorResponse() },
            { event ->
                val games = event.games
                ResponseEntity.ok(
                    UserQuizGameHistoryPageDtoOut(games.items, games.page, games.size, games.totalElements, games.totalPages),
                )
            },
        )
}
