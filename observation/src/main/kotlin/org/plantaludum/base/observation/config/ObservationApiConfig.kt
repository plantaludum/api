package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.application.workflows.GetImagesForTaxonUseCase
import org.plantaludum.base.observation.application.workflows.GetPreviewImagesForTaxaUseCase
import org.plantaludum.base.observation.application.workflows.IngestObservationsForTaxonUseCase
import org.plantaludum.base.observation.application.workflows.RefreshTaxonMediaUseCase
import org.plantaludum.base.observation.config.ObservationEnrichmentProperties
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class ObservationApiConfig {

  @Bean
  internal fun observationApiRegistration(
    gbifOccurrenceClientPort: GbifOccurrenceClientPort,
    findObservationPort: FindObservationPort,
    findMediaPort: FindMediaPort,
    observationEventPort: ObservationEventPort,
    mediaRefreshStatePort: MediaRefreshStatePort,
    enrichmentProperties: ObservationEnrichmentProperties,
    clock: Clock,
  ): ModuleApiRegistration<ObservationApi> {
    val ingestObservationsForTaxonUseCase = IngestObservationsForTaxonUseCase(gbifOccurrenceClientPort, findObservationPort, observationEventPort)
    val getImagesForTaxonUseCase = GetImagesForTaxonUseCase(findMediaPort, ingestObservationsForTaxonUseCase)
    val getPreviewImagesForTaxaUseCase = GetPreviewImagesForTaxaUseCase(findMediaPort)
    val refreshTaxonMediaUseCase = RefreshTaxonMediaUseCase(
      gbifOccurrenceClientPort = gbifOccurrenceClientPort,
      findObservationPort = findObservationPort,
      observationEventPort = observationEventPort,
      mediaRefreshStatePort = mediaRefreshStatePort,
      guardTtl = enrichmentProperties.media.guardTtl,
      failedRetryTtl = enrichmentProperties.media.failedRetryTtl,
      maxCachedObservations = enrichmentProperties.media.maxObservationsPerTaxon,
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
    })
  }
}
