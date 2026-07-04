package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.out.persistence.ObservationPersistenceAdapter
import org.plantaludum.base.observation.adapter.out.persistence.ObservationRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.observation.adapter.out.persistence"])
internal class ObservationPersistenceConfig {
  @Bean
  fun observationPersistenceAdapter(observationRepository: ObservationRepository): ObservationPersistenceAdapter =
    ObservationPersistenceAdapter(observationRepository)
}
