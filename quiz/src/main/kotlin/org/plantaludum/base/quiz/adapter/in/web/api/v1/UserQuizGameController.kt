package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import org.plantaludum.base.quiz.adapter.`in`.web.V1QuizPaths
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@PreAuthorize(HasRole.USER)
class UserQuizGameController(
    private val quizGameApi: UserQuizGameApi,
) {

    @PostMapping(V1QuizPaths.RECORD_GAME)
    suspend fun record(@CurrentUser user: AuthenticatedUser, @RequestBody dto: RecordUserQuizGameDtoIn): ResponseEntity<*> =
        quizGameApi.recordUserQuizGame(RecordUserQuizGameCommand(userId = user.id, game = dto))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.game) })

    @GetMapping(V1QuizPaths.GET_GAMES)
    suspend fun history(
        @CurrentUser user: AuthenticatedUser,
        @RequestParam(required = false) quizId: String?,
    ): ResponseEntity<*> =
        quizGameApi.getUserQuizGameHistory(GetUserQuizGameHistoryQuery(userId = user.id, quizId = quizId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.games) })
}
