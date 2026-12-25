package org.plantaludum.base.feedback.config

import org.plantaludum.base.feedback.adapter.`in`.scheduling.FeedbackForwardingScheduler
import org.plantaludum.base.feedback.adapter.out.linear.LinearIssueTracker
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.application.workflows.ForwardFeedbackUseCase
import org.plantaludum.base.feedback.domain.FeedbackType
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.type.AnnotatedTypeMetadata
import org.springframework.web.client.RestClient

/**
 * The forwarding exists only on a server, and only when every Linear property has a value.
 * Without them the endpoint still stores the feedbacks, and a later start with the properties
 * forwards them: a warning at the start names what is missing, and the start never fails.
 */
@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
internal class FeedbackForwardingConfig(properties: FeedbackLinearProperties) {

    init {
        val log = structuredLogger(FeedbackForwardingConfig::class)
        val missing = properties.missing()
        if (missing.isEmpty()) {
            log.atInfo { message = "Feedback forwarding to Linear active" }
        } else {
            log.atWarn {
                message = "Feedback forwarding to Linear inactive: properties without a value. " +
                    "Feedbacks are stored and wait"
                fields("missing_properties" to missing.joinToString(","))
            }
        }
    }

    @Bean(destroyMethod = "close")
    @Conditional(LinearConfigured::class)
    fun feedbackForwardingScheduler(
        properties: FeedbackLinearProperties,
        store: FeedbackStorePort,
        // The builder Spring Boot configures measures each call. A context without it (a module
        // test) gets a plain builder.
        restClientBuilder: ObjectProvider<RestClient.Builder>,
    ): FeedbackForwardingScheduler {
        val tracker = LinearIssueTracker(
            clientId = properties.clientId,
            clientSecret = properties.clientSecret,
            teamId = properties.teamId,
            projectId = properties.projectId,
            triageStateId = properties.triageStateId,
            labelIds = mapOf(
                FeedbackType.IMPROVEMENT to properties.labelIds.improvement,
                FeedbackType.IDEA to properties.labelIds.idea,
                FeedbackType.BUG to properties.labelIds.bug,
                FeedbackType.OTHER to properties.labelIds.other,
            ),
            baseUrl = properties.baseUrl,
            restClientBuilder = restClientBuilder.getIfAvailable { RestClient.builder() }
                .requestFactory(LinearIssueTracker.requestFactory()),
        )
        return FeedbackForwardingScheduler(ForwardFeedbackUseCase(store, tracker))
    }
}

/** Reads the same properties as [FeedbackLinearProperties], before any bean exists. */
internal class LinearConfigured : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean =
        Binder.get(context.environment)
            .bind(FeedbackLinearProperties.PREFIX, FeedbackLinearProperties::class.java)
            .map { it.missing().isEmpty() }
            .orElse(false) == true
}
