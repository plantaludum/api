package org.plantaludum.base.feed.config

import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.base.feed.application.workflows.GetFeedUseCase
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class FeedApiConfig {

  @Bean
  internal fun feedApiRegistration(
    quizApi: QuizApi,
  ): ModuleApiRegistration<FeedApi> {
    val getFeedUseCase = GetFeedUseCase(quizApi)

    return ModuleApiRegistry.register(FeedApi::class, object : FeedApi {
      override suspend fun getFeed(query: GetFeedQuery) = getFeedUseCase.execute(query)
    })
  }
}
