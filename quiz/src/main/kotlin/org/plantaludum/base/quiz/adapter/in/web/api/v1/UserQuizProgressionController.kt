package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionApi
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@PreAuthorize(HasRole.USER)
class UserQuizProgressionController(
    private val quizProgressionApi: UserQuizProgressionApi,
) {

    @GetMapping(V1QuizPaths.GET_PROGRESSION)
    suspend fun progression(
        @CurrentUser user: AuthenticatedUser,
        @RequestParam(required = false) quizId: String?,
    ): ResponseEntity<*> =
        quizProgressionApi.getUserQuizProgression(GetUserQuizProgressionQuery(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.progressions) })
}
