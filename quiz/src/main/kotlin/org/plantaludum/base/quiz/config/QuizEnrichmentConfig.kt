package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.adapter.`in`.scheduling.QuizEnrichmentScheduler
import org.plantaludum.base.quiz.adapter.out.module.QuizEnrichmentAdapter
import org.plantaludum.base.quiz.application.port.out.QuizEnrichmentOutboxPort
import org.plantaludum.base.quiz.application.workflows.DeliverQuizEnrichmentUseCase
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "observation.quiz-enrichment", name = ["enabled"], havingValue = "true")
internal class QuizEnrichmentConfig {
    @Bean(destroyMethod = "close")
    fun quizEnrichmentScheduler(outbox: QuizEnrichmentOutboxPort): QuizEnrichmentScheduler =
        QuizEnrichmentScheduler(DeliverQuizEnrichmentUseCase(outbox, QuizEnrichmentAdapter()))
}
