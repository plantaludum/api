package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@Tag(name = "quizzes", description = "Create and read quizzes.")
@RestController
class QuizController(
  private val quizApi: QuizApi,
) {

  @Operation(
    operationId = "createQuiz",
    summary = "Create a quiz",
    description = "Registers a user-authored quiz owned by the authenticated user.",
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
  suspend fun create(@CurrentUser user: AuthenticatedUser, @RequestBody dto: CreateQuizDtoIn): ResponseEntity<*> =
    quizApi.createQuiz(CreateQuizCommand(authorId = user.id, quizDto = dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.quizDto) })

  @Operation(
    operationId = "getQuiz",
    summary = "Get a quiz by id",
    description = "Returns a single quiz with its species.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The requested quiz.",
    content = [Content(schema = Schema(implementation = QuizDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "No quiz with this id.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1QuizPaths.GET_QUIZ)
  suspend fun getById(
    @Parameter(description = "Id of the quiz.") @PathVariable id: String,
  ): ResponseEntity<*> =
    quizApi.getQuizWithId(GetQuizWithIdQuery(id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.quizDto) })
}
