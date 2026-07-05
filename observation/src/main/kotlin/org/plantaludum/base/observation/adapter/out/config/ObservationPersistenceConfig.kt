package org.plantaludum.base.observation.adapter.out.config

import org.plantaludum.base.observation.adapter.out.persistence.ObservationPersistenceAdapter
import org.plantaludum.base.observation.adapter.out.persistence.ObservationRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

@Configuration
@EnableJdbcRepositories("org.plantaludum.base.observation")
internal class ObservationPersistenceConfig {

  @Bean
   fun observationPersistenceAdapter(
    observationRepository: ObservationRepository,
  ): ObservationPersistenceAdapter = ObservationPersistenceAdapter(observationRepository)

}
