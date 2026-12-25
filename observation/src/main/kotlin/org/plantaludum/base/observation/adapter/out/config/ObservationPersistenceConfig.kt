package org.plantaludum.base.observation.adapter.out.config

import org.plantaludum.base.observation.adapter.out.persistence.DatasetInformationPersistenceAdapter
import org.plantaludum.base.observation.adapter.out.persistence.MediaRefreshStateAdapter
import org.plantaludum.base.observation.adapter.out.persistence.ObservationPersistenceAdapter
import org.plantaludum.base.observation.adapter.out.persistence.ObservationRepository
import org.plantaludum.base.observation.adapter.out.persistence.RandomPhotosPersistenceAdapter
import org.plantaludum.base.observation.adapter.out.persistence.TaxonMediaRefreshRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager

@Configuration
@EnableJdbcRepositories("org.plantaludum.base.observation")
internal class ObservationPersistenceConfig {

  @Bean
  fun observationPersistenceAdapter(
    observationRepository: ObservationRepository,
    jdbcClient: JdbcClient,
    transactionManager: PlatformTransactionManager,
  ): ObservationPersistenceAdapter = ObservationPersistenceAdapter(observationRepository, jdbcClient, transactionManager)

  @Bean
  internal fun mediaRefreshStateAdapter(
    taxonMediaRefreshRepository: TaxonMediaRefreshRepository,
    jdbcClient: JdbcClient,
  ): MediaRefreshStateAdapter = MediaRefreshStateAdapter(taxonMediaRefreshRepository, jdbcClient)

  @Bean
  internal fun randomPhotosPersistenceAdapter(jdbcClient: JdbcClient): RandomPhotosPersistenceAdapter =
    RandomPhotosPersistenceAdapter(jdbcClient)

  @Bean
  internal fun datasetInformationPersistenceAdapter(jdbcClient: JdbcClient): DatasetInformationPersistenceAdapter =
    DatasetInformationPersistenceAdapter(jdbcClient)

}
