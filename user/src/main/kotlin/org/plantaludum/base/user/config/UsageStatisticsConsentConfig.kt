package org.plantaludum.base.user.config

import org.plantaludum.base.user.application.port.`in`.GetUsageStatisticsConsentQuery
import org.plantaludum.base.user.application.port.`in`.RecordUsageStatisticsConsentCommand
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentApi
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.application.workflows.GetUsageStatisticsConsentUseCase
import org.plantaludum.base.user.application.workflows.RecordUsageStatisticsConsentUseCase
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class UsageStatisticsConsentConfig {

    @Bean
    internal fun usageStatisticsConsentApi(consents: UsageStatisticsConsentPort): UsageStatisticsConsentApi {
        val get = GetUsageStatisticsConsentUseCase(consents)
        val record = RecordUsageStatisticsConsentUseCase(consents)

        return object : UsageStatisticsConsentApi {
            override suspend fun get(query: GetUsageStatisticsConsentQuery) = get.execute(query)

            override suspend fun record(command: RecordUsageStatisticsConsentCommand) = record.execute(command)
        }
    }
}
