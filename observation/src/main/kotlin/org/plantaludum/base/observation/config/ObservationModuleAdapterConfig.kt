package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.out.module.LocalObservationApi
import org.plantaludum.base.observation.adapter.out.module.LocalObservationImportApi
import org.plantaludum.base.observation.adapter.out.module.LocalTaxonObservationsEnrichmentApi
import org.plantaludum.base.observation.adapter.out.module.TaxonResolutionAdapter
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.ObservationImportApi
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class ObservationModuleAdapterConfig {
  @Bean
  fun observationApi(): ObservationApi = LocalObservationApi()

  @Bean
  fun observationImportApi(): ObservationImportApi = LocalObservationImportApi()

  @Bean
  fun taxonObservationsEnrichmentApi(): TaxonObservationsEnrichmentApi = LocalTaxonObservationsEnrichmentApi()

  @Bean
  internal fun taxonResolutionPort(): TaxonResolutionPort = TaxonResolutionAdapter()
}
