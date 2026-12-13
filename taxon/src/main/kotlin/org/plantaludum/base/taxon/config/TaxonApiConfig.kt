package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.base.taxon.application.workflows.FindTaxaByCanonicalNamesUseCase
import org.plantaludum.base.taxon.application.workflows.GetTaxonUseCase
import org.plantaludum.base.taxon.application.workflows.RegisterTaxonUseCase
import org.plantaludum.base.taxon.application.workflows.ResolveObservationTaxaUseCase
import org.plantaludum.base.taxon.application.workflows.SearchTaxaUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class TaxonApiConfig {

  @Bean
  internal fun getTaxonUseCase(findTaxonPort: FindTaxonPort): GetTaxonUseCase = GetTaxonUseCase(findTaxonPort)

  @Bean
  internal fun searchTaxaPort(findTaxonPort: FindTaxonPort, taxonMediaPort: TaxonMediaPort): SearchTaxaPort =
    SearchTaxaUseCase(findTaxonPort, taxonMediaPort)

  @Bean
  internal fun taxonApiRegistration(
    findTaxonPort: FindTaxonPort,
    taxonEventPort: TaxonEventPort,
    observationIngestionPort: ObservationIngestionPort,
    getTaxonUseCase: GetTaxonUseCase,
  ): ModuleApiRegistration<TaxonApi> {
    val registerTaxonUseCase = RegisterTaxonUseCase(findTaxonPort, taxonEventPort, observationIngestionPort)
    val findTaxaByCanonicalNamesUseCase = FindTaxaByCanonicalNamesUseCase(findTaxonPort)
    val resolveObservationTaxaUseCase = ResolveObservationTaxaUseCase(findTaxonPort)

    return ModuleApiRegistry.register(TaxonApi::class, object : TaxonApi {
      override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) =
        getTaxonUseCase.execute(query)

      override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
        getTaxonUseCase.executeBatch(query)

      override suspend fun registerTaxon(command: RegisterTaxonCommand) =
        registerTaxonUseCase.execute(command)

      override suspend fun getTaxaByCanonicalNames(query: GetTaxaByCanonicalNamesQuery) =
        findTaxaByCanonicalNamesUseCase.execute(query)

      override suspend fun resolveObservationTaxa(query: ResolveObservationTaxaQuery) =
        resolveObservationTaxaUseCase.execute(query)
    })
  }
}
