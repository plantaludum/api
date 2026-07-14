package org.plantaludum.base.feed.config

import org.plantaludum.base.feed.adapter.out.module.LocalFeedApi
import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class FeedModuleAdapterConfig {
  @Bean
  fun feedApi(): FeedApi = LocalFeedApi()
}
