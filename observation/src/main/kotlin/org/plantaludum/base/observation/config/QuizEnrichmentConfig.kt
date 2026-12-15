package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.`in`.scheduling.QuizEnrichmentScheduler
import org.plantaludum.base.observation.adapter.out.config.GbifClientProperties
import org.plantaludum.base.observation.adapter.out.dwca.QuizArchiveWorkspace
import org.plantaludum.base.observation.adapter.out.dwca.DwcaZipReader
import org.plantaludum.base.observation.adapter.out.gbif.PacedGbifOccurrenceClient
import org.plantaludum.base.observation.adapter.out.persistence.EnrichmentStoreAdapter
import org.plantaludum.base.observation.adapter.out.persistence.QuizBatchStoreAdapter
import org.plantaludum.base.observation.adapter.out.persistence.QuizMediaFillStoreAdapter
import org.plantaludum.base.observation.application.port.`in`.QuizEnrichmentApi
import org.plantaludum.base.observation.application.port.`in`.RunQuizEnrichment
import org.plantaludum.base.observation.application.port.out.EnrichmentStorePort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.QuizBatchStorePort
import org.plantaludum.base.observation.application.port.out.QuizDownloadPort
import org.plantaludum.base.observation.application.port.out.QuizMediaFillStorePort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.AcceptQuizEnrichmentUseCase
import org.plantaludum.base.observation.application.workflows.ImportDwcaUseCase
import org.plantaludum.base.observation.application.workflows.ImportQuizDownloadUseCase
import org.plantaludum.base.observation.application.workflows.FillQuizMediaUseCase
import org.plantaludum.base.observation.application.workflows.PrepareQuizDownloadUseCase
import org.plantaludum.base.observation.application.workflows.ProcessQuizDownloadUseCase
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

@Configuration("observationQuizEnrichmentConfig")
internal class QuizEnrichmentConfig {
    @Bean
    fun quizEnrichmentStore(jdbc: JdbcClient, manager: PlatformTransactionManager): EnrichmentStorePort =
        EnrichmentStoreAdapter(jdbc, manager)

    @Bean
    fun quizEnrichmentApiRegistration(
        store: EnrichmentStorePort,
        taxa: TaxonResolutionPort,
        properties: QuizEnrichmentProperties,
    ) = ModuleApiRegistry.register(
        QuizEnrichmentApi::class,
        AcceptQuizEnrichmentUseCase(store, taxa, properties.observationThreshold),
    )
}

@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "observation.quiz-enrichment", name = ["enabled"], havingValue = "true")
internal class ObservationQuizEnrichmentWorkersConfig {
    @Bean
    fun quizMediaFillStore(jdbc: JdbcClient, manager: PlatformTransactionManager): QuizMediaFillStorePort =
        QuizMediaFillStoreAdapter(jdbc, manager)

    @Bean
    fun quizBatchStore(
        jdbc: JdbcClient,
        manager: PlatformTransactionManager,
        properties: QuizEnrichmentProperties,
        gbif: QuizDownloadPort,
    ): QuizBatchStorePort = QuizBatchStoreAdapter(
        jdbc, manager, properties.observationThreshold, properties.observationTarget, properties.maxArchiveRecords, gbif.accountFingerprint,
    )

    @Bean(destroyMethod = "close")
    fun observationQuizEnrichmentScheduler(
        store: QuizBatchStorePort,
        gbif: QuizDownloadPort,
        client: GbifClientProperties,
        clock: Clock,
        properties: QuizEnrichmentProperties,
        dwca: DwcaZipReader,
        bulkLoad: ObservationBulkLoadPort,
        taxa: TaxonResolutionPort,
        fastStore: QuizMediaFillStorePort,
        occurrenceSearch: PacedGbifOccurrenceClient,
    ): QuizEnrichmentScheduler {
        val filter = GbifOccurrenceFilter(
            "50c9509d-22c7-4a22-a47d-8c48425ef4a7", "P", client.checklistKey, listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"),
        )
        val prepare = PrepareQuizDownloadUseCase(store, gbif, filter, taxa, properties.maxArchiveRecords)
        val remote = ProcessQuizDownloadUseCase(store, prepare, gbif, filter, clock, properties.maxArchiveRecords)
        val workspace = QuizArchiveWorkspace(Path.of(properties.archiveDirectory).toAbsolutePath())
        val importer = ImportQuizDownloadUseCase(
            store, gbif, workspace,
            dwca, ImportDwcaUseCase(dwca, bulkLoad, taxa), filter, properties.maxArchiveRecords,
        )
        return QuizEnrichmentScheduler(listOf(
            QuizEnrichmentScheduler.Lane("batch", 5_000, remote),
            QuizEnrichmentScheduler.Lane("archive", 5_000, importer),
            QuizEnrichmentScheduler.Lane("archive-diagnostic", 5_000, RunQuizEnrichment(importer::diagnoseNext)),
            QuizEnrichmentScheduler.Lane("fast", 1_000, FillQuizMediaUseCase(fastStore, occurrenceSearch, taxa)),
            QuizEnrichmentScheduler.Lane("archive-retention", 300_000, RunQuizEnrichment {
                workspace.purge(store::mayPurgeArchive)
                false
            }),
        ))
    }
}
