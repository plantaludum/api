package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(
    name = "quiz-statistics",
    description = "Play statistics: those of the authenticated user, and the public ones of any user.",
)
@RestController
@PreAuthorize(HasRole.USER)
class UserQuizStatisticsController(
    private val getUserQuizStatistics: GetUserQuizStatistics,
) {

    @Operation(
        operationId = "getQuizStatistics",
        summary = "Get the play statistics",
        description = "Returns the number of games the authenticated user completed, and the number of games " +
            "they completed on each day of the current week. The week is the seven days from Monday to Sunday " +
            "that contain the time of the request in the requested time zone, and a game counts on the day of " +
            "its end time in that time zone. Abandoned games never count. The response is a single object and " +
            "is not paginated; the days are in calendar order.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's play statistics.",
        content = [Content(schema = Schema(implementation = UserQuizStatisticsDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "The time zone is not a known identifier (INVALID_TIME_ZONE).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(responseCode = "401", description = "The request carries no valid token.", content = [Content()])
    @ApiResponse(responseCode = "403", description = "The user does not have the USER role.", content = [Content()])
    @GetMapping(V1QuizPaths.GET_STATISTICS)
    suspend fun statistics(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(
            description = "IANA time zone identifier used to build the week and to place each game on a day. " +
                "UTC when absent.",
            example = "Europe/Paris",
        )
        @RequestParam(required = false) timeZone: String?,
    ): ResponseEntity<*> =
        getUserQuizStatistics.execute(GetUserQuizStatisticsQuery(userId = user.id, timeZone = timeZone))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })
}
