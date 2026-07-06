package org.plantaludum.base.quiz.adapter.out.module

import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalUserQuizGameApi : UserQuizGameApi {
    override suspend fun recordUserQuizGame(command: RecordUserQuizGameCommand) =
        ModuleApiRegistry.require(UserQuizGameApi::class).recordUserQuizGame(command)

    override suspend fun getUserQuizGameHistory(query: GetUserQuizGameHistoryQuery) =
        ModuleApiRegistry.require(UserQuizGameApi::class).getUserQuizGameHistory(query)
}
