package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.`in`.scheduling.TaxonObservationsEnrichmentScheduler
import org.plantaludum.base.observation.adapter.out.config.GbifClientProperties
import org.plantaludum.base.observation.adapter.out.dwca.TaxonObservationsEnrichmentArchiveWorkspace
import org.plantaludum.base.observation.adapter.out.dwca.DwcaZipReader
import org.plantaludum.base.observation.adapter.out.gbif.PacedGbifOccurrenceClient
import org.plantaludum.base.observation.adapter.out.persistence.TaxonObservationsEnrichmentRequestStoreAdapter
import org.plantaludum.base.observation.adapter.out.persistence.TaxonObservationsEnrichmentBatchStoreAdapter
import org.plantaludum.base.observation.adapter.out.persistence.TaxonObservationsEnrichmentFastFillStoreAdapter
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentRequestStorePort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentFastFillStorePort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.AcceptTaxonObservationsEnrichmentUseCase
import org.plantaludum.base.observation.application.workflows.ImportDwcaUseCase
import org.plantaludum.base.observation.application.workflows.ImportTaxonObservationsEnrichmentDownloadUseCase
import org.plantaludum.base.observation.application.workflows.FillTaxonObservationsEnrichmentUseCase
import org.plantaludum.base.observation.application.workflows.PrepareTaxonObservationsEnrichmentDownloadUseCase
import org.plantaludum.base.observation.application.workflows.ProcessTaxonObservationsEnrichmentDownloadUseCase
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.nio.file.Path

@Configuration("observationTaxonObservationsEnrichmentConfig")
internal class TaxonObservationsEnrichmentConfig {
    @Bean
    fun taxonObservationsEnrichmentRequestStore(jdbc: JdbcClient, manager: PlatformTransactionManager): TaxonObservationsEnrichmentRequestStorePort =
        TaxonObservationsEnrichmentRequestStoreAdapter(jdbc, manager)

    @Bean
    fun taxonObservationsEnrichmentApiRegistration(
        store: TaxonObservationsEnrichmentRequestStorePort,
        taxa: TaxonResolutionPort,
        properties: TaxonObservationsEnrichmentProperties,
    ) = ModuleApiRegistry.register(
        TaxonObservationsEnrichmentApi::class,
        AcceptTaxonObservationsEnrichmentUseCase(store, taxa, properties.observationThreshold),
    )
}

@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "observation.taxon-observations-enrichment", name = ["enabled"], havingValue = "true")
internal class ObservationTaxonObservationsEnrichmentWorkersConfig {
    @Bean
    fun taxonObservationsEnrichmentFastFillStore(jdbc: JdbcClient, manager: PlatformTransactionManager): TaxonObservationsEnrichmentFastFillStorePort =
        TaxonObservationsEnrichmentFastFillStoreAdapter(jdbc, manager)

    @Bean
    fun taxonObservationsEnrichmentBatchStore(
        jdbc: JdbcClient,
        manager: PlatformTransactionManager,
        properties: TaxonObservationsEnrichmentProperties,
        gbif: TaxonObservationsEnrichmentDownloadPort,
    ): TaxonObservationsEnrichmentBatchStorePort = TaxonObservationsEnrichmentBatchStoreAdapter(
        jdbc, manager, properties.observationThreshold, properties.observationTarget, properties.maxArchiveRecords, gbif.accountFingerprint,
    )

    @Bean(destroyMethod = "close")
    fun observationTaxonObservationsEnrichmentScheduler(
        store: TaxonObservationsEnrichmentBatchStorePort,
        gbif: TaxonObservationsEnrichmentDownloadPort,
        client: GbifClientProperties,
        clock: Clock,
        properties: TaxonObservationsEnrichmentProperties,
        dwca: DwcaZipReader,
        bulkLoad: ObservationBulkLoadPort,
        taxa: TaxonResolutionPort,
        fastStore: TaxonObservationsEnrichmentFastFillStorePort,
        occurrenceSearch: PacedGbifOccurrenceClient,
    ): TaxonObservationsEnrichmentScheduler {
        val filter = GbifOccurrenceFilter(
            null, GbifTaxonSelection.Root("P"),
            client.checklistKey, listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"), humanObservationsOnly = true,
        )
        val prepare = PrepareTaxonObservationsEnrichmentDownloadUseCase(store, gbif, filter, taxa, properties.maxArchiveRecords)
        val remote = ProcessTaxonObservationsEnrichmentDownloadUseCase(store, prepare, gbif, filter, clock, properties.maxArchiveRecords)
        val workspace = TaxonObservationsEnrichmentArchiveWorkspace(Path.of(properties.archiveDirectory).toAbsolutePath())
        val importer = ImportTaxonObservationsEnrichmentDownloadUseCase(
            store, gbif, workspace,
            dwca, ImportDwcaUseCase(dwca, bulkLoad, taxa), filter, properties.maxArchiveRecords,
        )
        return TaxonObservationsEnrichmentScheduler(listOf(
            TaxonObservationsEnrichmentScheduler.Lane("batch", 5_000, remote),
            TaxonObservationsEnrichmentScheduler.Lane("archive", 5_000, importer),
            TaxonObservationsEnrichmentScheduler.Lane("archive-diagnostic", 5_000, RunTaxonObservationsEnrichment(importer::diagnoseNext)),
            TaxonObservationsEnrichmentScheduler.Lane("fast", 1_000, FillTaxonObservationsEnrichmentUseCase(fastStore, occurrenceSearch, taxa) { key, species ->
                gbif.confirmSubspecies(client.checklistKey, key, species)
            }),
            TaxonObservationsEnrichmentScheduler.Lane("archive-retention", 300_000, RunTaxonObservationsEnrichment {
                workspace.purge(store::mayPurgeArchive)
                false
            }),
        ))
    }
}
