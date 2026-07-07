package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "quiz-progression", description = "The authenticated user's per-quiz progression.")
@RestController
@PreAuthorize(HasRole.USER)
class UserQuizProgressionController(
    private val quizProgressionApi: UserQuizProgressionApi,
) {

    @Operation(
        operationId = "getQuizProgression",
        summary = "List quiz progression",
        description = "Returns the authenticated user's progression, optionally filtered to one quiz.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's progression entries.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = UserQuizProgressionDtoOut::class)))],
    )
    @GetMapping(V1QuizPaths.GET_PROGRESSION)
    suspend fun progression(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "When set, restrict progression to this quiz.")
        @RequestParam(required = false) quizId: String?,
    ): ResponseEntity<*> =
        quizProgressionApi.getUserQuizProgression(GetUserQuizProgressionQuery(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.progressions) })
}
