package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.adapter.out.module.LocalTaxonApi
import org.plantaludum.base.taxon.adapter.out.module.ObservationIngestionAdapter
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class TaxonModuleAdapterConfig {
  @Bean
  fun taxonApi(): TaxonApi = LocalTaxonApi()

  @Bean
  internal fun observationIngestionPort(): ObservationIngestionPort = ObservationIngestionAdapter()
}
