package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDtoOut
import org.plantaludum.common.application.error.ApplicationError
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * A controller of its own, without a role rule: [UserQuizStatisticsController] requires the USER
 * role on the whole class, and this operation answers every caller.
 */
@Tag(
    name = "quiz-statistics",
    description = "Play statistics: those of the authenticated user, and the public ones of any user.",
)
@RestController
class PublicUserQuizStatisticsController(
    private val getPublicUserQuizStatistics: GetPublicUserQuizStatistics,
) {

    @Operation(
        operationId = "getUserQuizStatistics",
        summary = "Get the play statistics of a user",
        description = "Returns the number of games a user completed, and the number of games they completed on " +
            "each day of the current week, with the same content and the same week rules as the statistics of " +
            "the authenticated user. The endpoint is public: it answers the same content to an anonymous caller " +
            "and to an authenticated one, whatever their roles. It carries no game, no quiz and no mistake. The " +
            "response is a single object and is not paginated; the days are in calendar order. A user without a " +
            "recorded profile answers `404`: an id that no account has, a deleted account, or an id that is not " +
            "a valid account id.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The play statistics of the user.",
        content = [Content(schema = Schema(implementation = UserQuizStatisticsDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "The time zone is not a known identifier (INVALID_TIME_ZONE).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No profile is recorded for this user (USER_PROFILE_NOT_FOUND).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "500",
        description = "The profile or the games could not be read (USER_PROFILE_LOOKUP_FAILED, " +
            "QUIZ_STATISTICS_LOOKUP_FAILED).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @GetMapping(V1QuizPaths.GET_USER_STATISTICS)
    suspend fun userStatistics(
        @Parameter(description = "Id of the user.", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
        @PathVariable userId: String,
        @Parameter(
            description = "IANA time zone identifier used to build the week and to place each game on a day. " +
                "UTC when absent.",
            example = "Europe/Paris",
        )
        @RequestParam(required = false) timeZone: String?,
    ): ResponseEntity<*> =
        getPublicUserQuizStatistics.execute(GetPublicUserQuizStatisticsQuery(userId = userId, timeZone = timeZone))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })
}
