package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.out.module.LocalObservationApi
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class ObservationModuleAdapterConfig {
  @Bean
  fun observationApi(): ObservationApi = LocalObservationApi()
}
