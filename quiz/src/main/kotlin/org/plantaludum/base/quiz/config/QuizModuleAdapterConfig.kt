package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.adapter.out.module.LocalQuizApi
import org.plantaludum.base.quiz.adapter.out.module.LocalUserQuizGameApi
import org.plantaludum.base.quiz.adapter.out.module.LocalUserQuizLikeApi
import org.plantaludum.base.quiz.adapter.out.module.LocalUserQuizProgressionApi
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeApi
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class QuizModuleAdapterConfig {
  @Bean
  fun quizApi(): QuizApi = LocalQuizApi()

  @Bean
  fun quizLikeApi(): UserQuizLikeApi = LocalUserQuizLikeApi()

  @Bean
  fun quizGameApi(): UserQuizGameApi = LocalUserQuizGameApi()

  @Bean
  fun quizProgressionApi(): UserQuizProgressionApi = LocalUserQuizProgressionApi()
}
