package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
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
        description = "Persists a completed or abandoned game the authenticated user played.",
    )
    @ApiResponse(
        responseCode = "201",
        description = "The recorded game.",
        content = [Content(schema = Schema(implementation = UserQuizGameDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "Invalid game payload (e.g. inconsistent errors or unknown species).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1QuizPaths.RECORD_GAME)
    suspend fun record(@CurrentUser user: AuthenticatedUser, @RequestBody dto: RecordUserQuizGameDtoIn): ResponseEntity<*> =
        quizGameApi.recordUserQuizGame(RecordUserQuizGameCommand(userId = user.id, game = dto))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.game) })

    @Operation(
        operationId = "getQuizGameHistory",
        summary = "List played quiz games",
        description = "Returns the authenticated user's game history, optionally filtered to one quiz.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's recorded games.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = UserQuizGameDtoOut::class)))],
    )
    @GetMapping(V1QuizPaths.GET_GAMES)
    suspend fun history(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "When set, restrict the history to this quiz.")
        @RequestParam(required = false) quizId: String?,
    ): ResponseEntity<*> =
        quizGameApi.getUserQuizGameHistory(GetUserQuizGameHistoryQuery(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.games) })
}
