package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.adapter.out.module.LocalTaxonApi
import org.plantaludum.base.taxon.adapter.out.module.ObservationIngestionAdapter
import org.plantaludum.base.taxon.adapter.out.module.ObservationMediaAdapter
import org.plantaludum.base.taxon.adapter.out.module.LocalTaxonImportApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonImportApi
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class TaxonModuleAdapterConfig {
  @Bean
  fun taxonApi(): TaxonApi = LocalTaxonApi()

  @Bean
  fun taxonImportApi(): TaxonImportApi = LocalTaxonImportApi()

  @Bean
  internal fun observationIngestionPort(): ObservationIngestionPort = ObservationIngestionAdapter()

  @Bean
  internal fun taxonMediaPort(): TaxonMediaPort = ObservationMediaAdapter()
}
