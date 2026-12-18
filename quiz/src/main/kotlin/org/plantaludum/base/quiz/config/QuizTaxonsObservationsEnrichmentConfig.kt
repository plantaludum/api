package org.plantaludum.base.quiz.config

import org.plantaludum.base.quiz.adapter.`in`.scheduling.QuizTaxonsObservationsEnrichmentScheduler
import org.plantaludum.base.quiz.adapter.out.module.QuizTaxonsObservationsEnrichmentAdapter
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.base.quiz.application.workflows.DeliverQuizTaxonsObservationsEnrichmentUseCase
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("!cli")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "observation.taxon-observations-enrichment", name = ["enabled"], havingValue = "true")
internal class QuizTaxonsObservationsEnrichmentConfig {
    @Bean(destroyMethod = "close")
    fun quizTaxonsObservationsEnrichmentScheduler(outbox: QuizTaxonsObservationsEnrichmentOutboxPort): QuizTaxonsObservationsEnrichmentScheduler =
        QuizTaxonsObservationsEnrichmentScheduler(DeliverQuizTaxonsObservationsEnrichmentUseCase(outbox, QuizTaxonsObservationsEnrichmentAdapter()))
}
