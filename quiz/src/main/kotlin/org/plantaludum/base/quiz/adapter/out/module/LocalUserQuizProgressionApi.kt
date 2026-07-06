package org.plantaludum.base.quiz.adapter.out.module

import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionApi
import org.plantaludum.common.context.ModuleApiRegistry

class LocalUserQuizProgressionApi : UserQuizProgressionApi {
    override suspend fun getUserQuizProgression(query: GetUserQuizProgressionQuery) =
        ModuleApiRegistry.require(UserQuizProgressionApi::class).getUserQuizProgression(query)
}
