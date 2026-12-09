package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@Tag(name = "quiz-likes", description = "Quizzes the authenticated user has liked.")
@RestController
@PreAuthorize(HasRole.USER)
class UserQuizLikeController(
    private val quizLikeApi: UserQuizLikeApi,
) {

    @Operation(
        operationId = "likeQuiz",
        summary = "Like a quiz",
        description = "Records a like from the authenticated user on a quiz. Only a quiz the caller " +
            "can see may be liked: GLOBAL, the caller's own, or FRIEND of an accepted friend.",
    )
    @ApiResponse(
        responseCode = "201",
        description = "The created like.",
        content = [Content(schema = Schema(implementation = UserQuizLikeDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The quiz is already liked.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No quiz with this id is visible to the caller (unknown or not visible).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1QuizPaths.LIKE_QUIZ)
    suspend fun like(@CurrentUser user: AuthenticatedUser, @RequestBody dto: LikeQuizDtoIn): ResponseEntity<*> =
        quizLikeApi.likeQuiz(LikeQuizCommand(userId = user.id, quizId = dto.quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.like) })

    @Operation(
        operationId = "unlikeQuiz",
        summary = "Unlike a quiz",
        description = "Removes the authenticated user's like from a quiz.",
    )
    @ApiResponse(responseCode = "204", description = "The like was removed.", content = [Content()])
    @ApiResponse(
        responseCode = "404",
        description = "The quiz was not liked.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @DeleteMapping(V1QuizPaths.UNLIKE_QUIZ)
    suspend fun unlike(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the quiz to unlike.") @PathVariable quizId: String,
    ): ResponseEntity<*> =
        quizLikeApi.unlikeQuiz(UnlikeQuizCommand(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @Operation(
        operationId = "getLikedQuizzes",
        summary = "List liked quizzes",
        description = "Returns the raw list of likes the authenticated user has placed on quizzes: " +
            "not paginated, without quiz payload, order not guaranteed. To browse liked quizzes, " +
            "use the quiz search with `liked=true`.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's likes.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = UserQuizLikeDtoOut::class)))],
    )
    @GetMapping(V1QuizPaths.GET_LIKES)
    suspend fun likes(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        quizLikeApi.getLikedQuizzes(GetLikedQuizzesQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.likes) })
}
