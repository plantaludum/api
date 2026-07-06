package org.plantaludum.base.quiz.adapter.out.module

import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeApi
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalUserQuizLikeApi : UserQuizLikeApi {
    override suspend fun likeQuiz(command: LikeQuizCommand) =
        ModuleApiRegistry.require(UserQuizLikeApi::class).likeQuiz(command)

    override suspend fun unlikeQuiz(command: UnlikeQuizCommand) =
        ModuleApiRegistry.require(UserQuizLikeApi::class).unlikeQuiz(command)

    override suspend fun getLikedQuizzes(query: GetLikedQuizzesQuery) =
        ModuleApiRegistry.require(UserQuizLikeApi::class).getLikedQuizzes(query)
}
