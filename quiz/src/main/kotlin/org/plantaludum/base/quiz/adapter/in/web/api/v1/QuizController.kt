package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class QuizController(
  private val quizApi: QuizApi,
) {

  @PostMapping(V1QuizPaths.CREATE_QUIZ)
  @PreAuthorize(HasRole.USER)
  suspend fun create(@CurrentUser user: AuthenticatedUser, @RequestBody dto: CreateQuizDtoIn): ResponseEntity<*> =
    quizApi.createQuiz(CreateQuizCommand(authorId = user.id, quizDto = dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.quizDto) })

  @GetMapping(V1QuizPaths.GET_QUIZ)
  suspend fun getById(@PathVariable id: String): ResponseEntity<*> =
    quizApi.getQuizWithId(GetQuizWithIdQuery(id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.quizDto) })
}

private fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
  ResponseEntity.status(
    when (this) {
      is NotFoundApplicationError -> HttpStatus.NOT_FOUND
      is ConflictApplicationError -> HttpStatus.CONFLICT
      is ValidationApplicationError -> HttpStatus.BAD_REQUEST
      is AuthorizationApplicationError -> HttpStatus.FORBIDDEN
      else -> HttpStatus.INTERNAL_SERVER_ERROR
    }
  ).body(this)
