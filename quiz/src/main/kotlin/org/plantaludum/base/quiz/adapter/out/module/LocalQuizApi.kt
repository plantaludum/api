package org.plantaludum.base.quiz.adapter.out.module

import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalQuizApi : QuizApi {
  override suspend fun getQuizWithId(query: GetQuizWithIdQuery) =
    ModuleApiRegistry.require(QuizApi::class).getQuizWithId(query)

  override suspend fun createQuiz(command: CreateQuizCommand) =
    ModuleApiRegistry.require(QuizApi::class).createQuiz(command)

  override suspend fun updateQuiz(command: UpdateQuizCommand) =
    ModuleApiRegistry.require(QuizApi::class).updateQuiz(command)

  override suspend fun deleteQuiz(command: DeleteQuizCommand) =
    ModuleApiRegistry.require(QuizApi::class).deleteQuiz(command)

  override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
    ModuleApiRegistry.require(QuizApi::class).searchQuizzes(query)

  override suspend fun getQuizDetail(query: GetQuizDetailQuery) =
    ModuleApiRegistry.require(QuizApi::class).getQuizDetail(query)

  override suspend fun getQuizGamePhotos(query: GetQuizGamePhotosQuery) =
    ModuleApiRegistry.require(QuizApi::class).getQuizGamePhotos(query)
}
