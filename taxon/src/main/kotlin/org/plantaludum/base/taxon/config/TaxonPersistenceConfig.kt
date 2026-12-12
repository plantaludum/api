package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.adapter.out.persistence.TaxonPersistenceAdapter
import org.plantaludum.base.taxon.adapter.out.persistence.TaxonEnrichmentStateAdapter
import org.plantaludum.base.taxon.adapter.out.persistence.TaxonRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.simple.JdbcClient

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.taxon.adapter.out.persistence"])
internal class TaxonPersistenceConfig {
  @Bean
  fun taxonPersistenceAdapter(
    taxonRepository: TaxonRepository,
    jdbcAggregateOperations: JdbcAggregateOperations,
    jdbcClient: JdbcClient,
  ): TaxonPersistenceAdapter = TaxonPersistenceAdapter(taxonRepository, jdbcAggregateOperations, jdbcClient)

  @Bean
  internal fun taxonEnrichmentStateAdapter(jdbcClient: JdbcClient): TaxonEnrichmentStateAdapter =
    TaxonEnrichmentStateAdapter(jdbcClient)
}
