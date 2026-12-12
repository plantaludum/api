package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.adapter.out.async.VernacularNameTopUpAdapter
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.RefreshTaxonVernacularNameCommand
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.GbifVernacularNamePort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEnrichmentStatePort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.base.taxon.application.port.out.VernacularNameTopUp
import org.plantaludum.base.taxon.application.workflows.GetTaxonUseCase
import org.plantaludum.base.taxon.application.workflows.RefreshTaxonVernacularNameUseCase
import org.plantaludum.base.taxon.application.workflows.RegisterTaxonUseCase
import org.plantaludum.base.taxon.application.workflows.SearchTaxaUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class TaxonApiConfig {

  @Bean
  internal fun getTaxonUseCase(
    findTaxonPort: FindTaxonPort,
    vernacularNameTopUp: VernacularNameTopUp,
  ): GetTaxonUseCase = GetTaxonUseCase(findTaxonPort, vernacularNameTopUp)

  @Bean
  internal fun searchTaxaPort(findTaxonPort: FindTaxonPort, taxonMediaPort: TaxonMediaPort): SearchTaxaPort =
    SearchTaxaUseCase(findTaxonPort, taxonMediaPort)

  @Bean
  internal fun refreshTaxonVernacularNameUseCase(
    findTaxonPort: FindTaxonPort,
    taxonEventPort: TaxonEventPort,
    gbifVernacularNamePort: GbifVernacularNamePort,
    taxonEnrichmentStatePort: TaxonEnrichmentStatePort,
    enrichmentProperties: TaxonEnrichmentProperties,
    clock: Clock,
  ): RefreshTaxonVernacularNameUseCase = RefreshTaxonVernacularNameUseCase(
    findTaxonPort = findTaxonPort,
    taxonEventPort = taxonEventPort,
    gbifVernacularNamePort = gbifVernacularNamePort,
    enrichmentStatePort = taxonEnrichmentStatePort,
    guardTtl = enrichmentProperties.vernacular.guardTtl,
    failedRetryTtl = enrichmentProperties.vernacular.failedRetryTtl,
    clock = clock,
  )

  /**
   * Read-path top-up. Owns a bounded coroutine scope, closed with the application context so no
   * in-flight refresh outlives the app.
   */
  @Bean(destroyMethod = "close")
  internal fun vernacularNameTopUp(
    refreshTaxonVernacularNameUseCase: RefreshTaxonVernacularNameUseCase,
    enrichmentProperties: TaxonEnrichmentProperties,
  ): VernacularNameTopUpAdapter = VernacularNameTopUpAdapter(
    refresh = { taxonId ->
      refreshTaxonVernacularNameUseCase.execute(RefreshTaxonVernacularNameCommand(taxonId = taxonId))
    },
    enabled = enrichmentProperties.vernacular.topUpEnabled,
    maxTaxa = enrichmentProperties.vernacular.topUpMaxTaxa,
  )

  @Bean
  internal fun taxonApiRegistration(
    findTaxonPort: FindTaxonPort,
    taxonEventPort: TaxonEventPort,
    observationIngestionPort: ObservationIngestionPort,
    gbifVernacularNamePort: GbifVernacularNamePort,
    getTaxonUseCase: GetTaxonUseCase,
    refreshTaxonVernacularNameUseCase: RefreshTaxonVernacularNameUseCase,
  ): ModuleApiRegistration<TaxonApi> {
    val registerTaxonUseCase =
      RegisterTaxonUseCase(findTaxonPort, taxonEventPort, observationIngestionPort, gbifVernacularNamePort)

    return ModuleApiRegistry.register(TaxonApi::class, object : TaxonApi {
      override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) =
        getTaxonUseCase.execute(query)

      override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
        getTaxonUseCase.executeBatch(query)

      override suspend fun registerTaxon(command: RegisterTaxonCommand) =
        registerTaxonUseCase.execute(command)

      override suspend fun refreshTaxonVernacularName(command: RefreshTaxonVernacularNameCommand) =
        refreshTaxonVernacularNameUseCase.execute(command)
    })
  }
}
