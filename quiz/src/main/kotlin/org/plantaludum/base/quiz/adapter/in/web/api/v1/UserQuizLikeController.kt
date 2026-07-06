package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeApi
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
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

@RestController
@PreAuthorize(HasRole.USER)
class UserQuizLikeController(
    private val quizLikeApi: UserQuizLikeApi,
) {

    @PostMapping(V1QuizPaths.LIKE_QUIZ)
    suspend fun like(@CurrentUser user: AuthenticatedUser, @RequestBody dto: LikeQuizDtoIn): ResponseEntity<*> =
        quizLikeApi.likeQuiz(LikeQuizCommand(userId = user.id, quizId = dto.quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.like) })

    @DeleteMapping(V1QuizPaths.UNLIKE_QUIZ)
    suspend fun unlike(@CurrentUser user: AuthenticatedUser, @PathVariable quizId: String): ResponseEntity<*> =
        quizLikeApi.unlikeQuiz(UnlikeQuizCommand(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @GetMapping(V1QuizPaths.GET_LIKES)
    suspend fun likes(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        quizLikeApi.getLikedQuizzes(GetLikedQuizzesQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.likes) })
}
