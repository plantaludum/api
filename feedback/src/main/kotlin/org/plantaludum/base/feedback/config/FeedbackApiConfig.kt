package org.plantaludum.base.feedback.config

import org.plantaludum.base.feedback.adapter.out.persistence.FeedbackStoreAdapter
import org.plantaludum.base.feedback.application.port.`in`.FeedbackApi
import org.plantaludum.base.feedback.application.port.`in`.SubmitFeedbackCommand
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.application.workflows.SubmitFeedbackUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate

@Configuration
class FeedbackApiConfig {

    @Bean
    internal fun feedbackStore(jdbc: NamedParameterJdbcTemplate): FeedbackStorePort = FeedbackStoreAdapter(jdbc)

    @Bean
    internal fun feedbackApiRegistration(store: FeedbackStorePort): ModuleApiRegistration<FeedbackApi> {
        val submit = SubmitFeedbackUseCase(store)

        return ModuleApiRegistry.register(FeedbackApi::class, object : FeedbackApi {
            override suspend fun submit(command: SubmitFeedbackCommand) = submit.execute(command)
        })
    }

    /**
     * The bean the web adapter receives is the one the registry hands out, so that each
     * submission is measured as a use case. The parameter only orders the two beans.
     */
    @Bean
    @Suppress("UNUSED_PARAMETER")
    internal fun feedbackApi(registration: ModuleApiRegistration<FeedbackApi>): FeedbackApi =
        ModuleApiRegistry.require(FeedbackApi::class)
}
