package org.plantaludum.base.taxon.config

import org.plantaludum.base.taxon.adapter.out.coldp.ColdpFileReader
import org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.EnsureColSubspeciesCommand
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonImportApi
import org.plantaludum.base.taxon.application.port.out.ColdpSourcePort
import org.plantaludum.base.taxon.application.port.out.TaxonBulkLoadPort
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.base.taxon.application.workflows.FindTaxaByCanonicalNamesUseCase
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesPort
import org.plantaludum.base.taxon.application.workflows.GetTaxonUseCase
import org.plantaludum.base.taxon.application.workflows.GetTaxonVernacularNamesUseCase
import org.plantaludum.base.taxon.application.workflows.ImportColdpUseCase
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
  internal fun taxonVernacularNamesPort(findTaxonPort: FindTaxonPort): TaxonVernacularNamesPort =
    GetTaxonVernacularNamesUseCase(findTaxonPort)

  @Bean
  internal fun coldpSourcePort(): ColdpSourcePort = ColdpFileReader()

  @Bean
  internal fun taxonImportApiRegistration(
    coldpSourcePort: ColdpSourcePort,
    taxonBulkLoadPort: TaxonBulkLoadPort,
  ): ModuleApiRegistration<TaxonImportApi> {
    val importColdpUseCase = ImportColdpUseCase(coldpSourcePort, taxonBulkLoadPort)
    return ModuleApiRegistry.register(TaxonImportApi::class, object : TaxonImportApi {
      override suspend fun importColdp(command: ImportColdpCommand) = importColdpUseCase.execute(command)
    })
  }

  @Bean
  internal fun taxonApiRegistration(
    findTaxonPort: FindTaxonPort,
    taxonEventPort: TaxonEventPort,
    getTaxonUseCase: GetTaxonUseCase,
  ): ModuleApiRegistration<TaxonApi> {
    val findTaxaByCanonicalNamesUseCase = FindTaxaByCanonicalNamesUseCase(findTaxonPort)
    val resolveObservationTaxaUseCase = ResolveObservationTaxaUseCase(findTaxonPort)

    return ModuleApiRegistry.register(TaxonApi::class, object : TaxonApi {
      override suspend fun ensureColSubspecies(command: EnsureColSubspeciesCommand) =
        taxonEventPort.ensureColSubspecies(command).mapLeft { ApplicationError.Validation(message = it.message) }

      override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) =
        getTaxonUseCase.execute(query)

      override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
        getTaxonUseCase.executeBatch(query)

      override suspend fun getTaxaByCanonicalNames(query: GetTaxaByCanonicalNamesQuery) =
        findTaxaByCanonicalNamesUseCase.execute(query)

      override suspend fun getAcceptedTaxaByCanonicalNames(query: GetAcceptedTaxaByCanonicalNamesQuery) =
        findTaxaByCanonicalNamesUseCase.executeAnyRank(query)

      override suspend fun resolveObservationTaxa(query: ResolveObservationTaxaQuery) =
        resolveObservationTaxaUseCase.execute(query)
    })
  }
}
