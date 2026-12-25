package org.plantaludum.base.observation.config

import org.plantaludum.base.observation.adapter.`in`.scheduling.GbifDatasetMetadataScheduler
import org.plantaludum.base.observation.application.port.out.DatasetInformationStorePort
import org.plantaludum.base.observation.application.port.out.ReadGbifDatasetPort
import org.plantaludum.base.observation.application.workflows.RefreshDatasetInformationUseCase
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.time.Clock

@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "observation.dataset-metadata", name = ["enabled"], havingValue = "true")
internal class DatasetMetadataConfig {

    @Bean(destroyMethod = "close")
    fun gbifDatasetMetadataScheduler(
        store: DatasetInformationStorePort,
        gbif: ReadGbifDatasetPort,
        clock: Clock,
        properties: DatasetMetadataProperties,
    ): GbifDatasetMetadataScheduler = GbifDatasetMetadataScheduler(
        RefreshDatasetInformationUseCase(store, gbif, clock, properties.batchSize, properties.refreshPeriod, properties.retryDelay),
        properties.period,
    )
}
