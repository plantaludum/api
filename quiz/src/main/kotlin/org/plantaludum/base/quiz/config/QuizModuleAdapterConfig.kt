package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.adapter.out.module.LocalQuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class QuizModuleAdapterConfig {
  @Bean
  fun quizApi(): QuizApi = LocalQuizApi()
}
