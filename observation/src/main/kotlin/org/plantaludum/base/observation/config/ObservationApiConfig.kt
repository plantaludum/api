package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.out.async.MediaFillScheduler
import org.plantaludum.base.observation.adapter.out.gbif.GbifOccurrenceClientAdapter
import org.plantaludum.base.observation.adapter.out.gbif.PacedGbifOccurrenceClient
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsPort
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.DrawPhotosForTaxaUseCase
import org.plantaludum.base.observation.application.workflows.GetCachedImagesForTaxaUseCase
import org.plantaludum.base.observation.application.workflows.GetImagesForTaxonUseCase
import org.plantaludum.base.observation.application.workflows.GetObservationsForTaxaUseCase
import org.plantaludum.base.observation.application.workflows.GetPreviewImagesForTaxaUseCase
import org.plantaludum.base.observation.application.workflows.GetSearchPreviewsUseCase
import org.plantaludum.base.observation.application.workflows.GetTaxaPreviewsUseCase
import org.plantaludum.base.observation.application.workflows.IngestObservationsForTaxonUseCase
import org.plantaludum.base.observation.application.workflows.RefreshTaxonMediaUseCase
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesPort
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesPort
import org.plantaludum.base.observation.application.port.out.FindPhotoSourcesPort
import org.plantaludum.base.observation.application.port.out.FindRandomPhotosPort
import org.plantaludum.base.observation.application.port.out.FindTaxonPhotosPort
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosPort
import org.plantaludum.base.observation.application.workflows.GetTaxonPhotosUseCase
import org.plantaludum.base.observation.application.service.RandomPhotoPool
import org.plantaludum.base.observation.application.workflows.GetPhotoSourcesUseCase
import org.plantaludum.base.observation.application.workflows.GetRandomImagesUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class ObservationApiConfig {

  /**
   * The only GBIF occurrence client that use cases receive: every server-side call shares one
   * pace, whatever its use case. Injected by its concrete type, because the raw adapter is a bean
   * of the same port type.
   */
  @Bean
  internal fun pacedGbifOccurrenceClient(
    gbifOccurrenceClientAdapter: GbifOccurrenceClientAdapter,
    enrichmentProperties: ObservationEnrichmentProperties,
  ): PacedGbifOccurrenceClient =
    PacedGbifOccurrenceClient(gbifOccurrenceClientAdapter, enrichmentProperties.media.gbifMinInterval)

  @Bean
  internal fun refreshTaxonMediaUseCase(
    pacedGbifOccurrenceClient: PacedGbifOccurrenceClient,
    findObservationPort: FindObservationPort,
    observationEventPort: ObservationEventPort,
    mediaRefreshStatePort: MediaRefreshStatePort,
    taxonResolutionPort: TaxonResolutionPort,
    enrichmentProperties: ObservationEnrichmentProperties,
    clock: Clock,
  ): RefreshTaxonMediaUseCase = RefreshTaxonMediaUseCase(
    gbifOccurrenceClientPort = pacedGbifOccurrenceClient,
    findObservationPort = findObservationPort,
    observationEventPort = observationEventPort,
    mediaRefreshStatePort = mediaRefreshStatePort,
    taxonResolutionPort = taxonResolutionPort,
    guardTtl = enrichmentProperties.media.guardTtl,
    failedRetryTtl = enrichmentProperties.media.failedRetryTtl,
    maxCachedObservations = enrichmentProperties.media.maxObservationsPerTaxon,
    clock = clock,
  )

  /** Closed with the context, which cancels the fills still queued. */
  @Bean(destroyMethod = "close")
  internal fun mediaFillScheduler(
    refreshTaxonMediaUseCase: RefreshTaxonMediaUseCase,
    enrichmentProperties: ObservationEnrichmentProperties,
  ): MediaFillScheduler {
    val media = enrichmentProperties.media
    val detail = enrichmentProperties.detail
    val search = enrichmentProperties.search
    return MediaFillScheduler(
      refresh = refreshTaxonMediaUseCase::execute,
      settings = MediaFillScheduler.Settings(
        detail = MediaFillScheduler.Lane(
          enabled = detail.enabled,
          fetchTarget = detail.topUpTarget,
          // Two pages of `topUpTarget` cover a page of records that GBIF returns without usable media.
          fetchPages = 2,
          maxQueue = detail.maxQueue,
        ),
        search = MediaFillScheduler.Lane(
          enabled = search.enabled,
          fetchTarget = search.topUpTarget,
          fetchPages = search.fetchPages,
          maxQueue = search.maxQueue,
        ),
        photosEnabled = enrichmentProperties.photos.enabled,
        searchBurst = search.burst,
        breakerFailures = media.breakerFailures,
        breakerCooldown = media.breakerCooldown,
      ),
    )
  }

  @Bean
  internal fun randomPhotoPool(findRandomPhotosPort: FindRandomPhotosPort, clock: Clock): RandomPhotoPool =
    RandomPhotoPool(findRandomPhotosPort, clock)

  @Bean
  internal fun getRandomImagesPort(randomPhotoPool: RandomPhotoPool): GetRandomImagesPort =
    GetRandomImagesUseCase(randomPhotoPool)

  @Bean
  internal fun getPhotoSourcesPort(findPhotoSourcesPort: FindPhotoSourcesPort): GetPhotoSourcesPort =
    GetPhotoSourcesUseCase(findPhotoSourcesPort)

  @Bean
  internal fun getTaxaPreviewsPort(
    findObservationPort: FindObservationPort,
    mediaFillScheduler: MediaFillScheduler,
  ): GetTaxaPreviewsPort = GetTaxaPreviewsUseCase(findObservationPort, mediaFillScheduler)

  @Bean
  internal fun getTaxonPhotosPort(
    findTaxonPhotosPort: FindTaxonPhotosPort,
    taxonResolutionPort: TaxonResolutionPort,
    mediaRefreshStatePort: MediaRefreshStatePort,
    mediaFillScheduler: MediaFillScheduler,
    enrichmentProperties: ObservationEnrichmentProperties,
    clock: Clock,
  ): GetTaxonPhotosPort = GetTaxonPhotosUseCase(
    findTaxonPhotosPort = findTaxonPhotosPort,
    taxonResolutionPort = taxonResolutionPort,
    mediaRefreshStatePort = mediaRefreshStatePort,
    mediaFillPort = mediaFillScheduler,
    settings = GetTaxonPhotosUseCase.Settings(
      enabled = enrichmentProperties.photos.enabled,
      topUpBelow = enrichmentProperties.photos.topUpBelow,
      waitBudget = enrichmentProperties.photos.waitBudget,
      guardTtl = enrichmentProperties.media.guardTtl,
      failedRetryTtl = enrichmentProperties.media.failedRetryTtl,
    ),
    clock = clock,
  )

  @Bean
  internal fun observationApiRegistration(
    pacedGbifOccurrenceClient: PacedGbifOccurrenceClient,
    findObservationPort: FindObservationPort,
    findMediaPort: FindMediaPort,
    observationEventPort: ObservationEventPort,
    refreshTaxonMediaUseCase: RefreshTaxonMediaUseCase,
    mediaFillScheduler: MediaFillScheduler,
    taxonResolutionPort: TaxonResolutionPort,
    enrichmentProperties: ObservationEnrichmentProperties,
    mediaRefreshStatePort: MediaRefreshStatePort,
    clock: Clock,
  ): ModuleApiRegistration<ObservationApi> {
    val detail = enrichmentProperties.detail
    val ingestObservationsForTaxonUseCase =
      IngestObservationsForTaxonUseCase(pacedGbifOccurrenceClient, findObservationPort, observationEventPort, taxonResolutionPort)
    val getImagesForTaxonUseCase = GetImagesForTaxonUseCase(findMediaPort, ingestObservationsForTaxonUseCase)
    val getPreviewImagesForTaxaUseCase = GetPreviewImagesForTaxaUseCase(findMediaPort)
    val getCachedImagesForTaxaUseCase = GetCachedImagesForTaxaUseCase(findObservationPort)
    val drawPhotosForTaxaUseCase = DrawPhotosForTaxaUseCase(findObservationPort)
    val getObservationsForTaxaUseCase = GetObservationsForTaxaUseCase(
      findObservationPort = findObservationPort,
      mediaFillPort = mediaFillScheduler,
      settings = GetObservationsForTaxaUseCase.Settings(
        enabled = detail.enabled,
        topUpBelow = detail.topUpBelow,
        maxTaxaPerRequest = detail.maxTaxaPerRequest,
        waitBudget = detail.waitBudget,
      ),
    )

    val getSearchPreviewsUseCase = GetSearchPreviewsUseCase(
      findObservationPort = findObservationPort,
      mediaRefreshStatePort = mediaRefreshStatePort,
      mediaFillPort = mediaFillScheduler,
      settings = GetSearchPreviewsUseCase.Settings(
        enabled = enrichmentProperties.search.enabled,
        guardTtl = enrichmentProperties.media.guardTtl,
        failedRetryTtl = enrichmentProperties.media.failedRetryTtl,
      ),
      clock = clock,
    )

    return ModuleApiRegistry.register(ObservationApi::class, object : ObservationApi {
      override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) =
        ingestObservationsForTaxonUseCase.execute(command)

      override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) =
        getImagesForTaxonUseCase.execute(query)

      override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) =
        getPreviewImagesForTaxaUseCase.execute(query)

      override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) =
        refreshTaxonMediaUseCase.execute(command)

      override suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery) =
        getObservationsForTaxaUseCase.execute(query)

      override suspend fun getCachedImagesForTaxa(query: GetCachedImagesForTaxaQuery) =
        getCachedImagesForTaxaUseCase.execute(query)

      override suspend fun drawPhotosForTaxa(query: DrawPhotosForTaxaQuery) =
        drawPhotosForTaxaUseCase.execute(query)

      override suspend fun getSearchPreviews(query: GetSearchPreviewsQuery) =
        getSearchPreviewsUseCase.execute(query)
    })
  }
}
