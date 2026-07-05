package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.workflows.CreateQuizUseCase
import org.plantaludum.base.quiz.application.workflows.GetQuizUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class QuizApiConfig {

  @Bean
  internal fun quizApiRegistration(
    findQuizPort: FindQuizPort,
    quizEventPort: QuizEventPort,
  ): ModuleApiRegistration<QuizApi> {
    val getQuizUseCase = GetQuizUseCase(findQuizPort)
    val createQuizUseCase = CreateQuizUseCase(quizEventPort)

    return ModuleApiRegistry.register(QuizApi::class, object : QuizApi {
      override suspend fun getQuizWithId(query: GetQuizWithIdQuery) =
        getQuizUseCase.execute(query)

      override suspend fun createQuiz(command: CreateQuizCommand) =
        createQuizUseCase.execute(command)
    })
  }
}
