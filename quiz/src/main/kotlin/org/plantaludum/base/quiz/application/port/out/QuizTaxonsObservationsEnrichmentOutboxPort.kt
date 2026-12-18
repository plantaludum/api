package org.plantaludum.base.quiz.application.port.out

import java.util.UUID

internal data class QuizTaxonsObservationsEnrichmentLease(
    val quizId: String,
    val taxonIds: List<String>,
    val token: UUID,
)

internal interface QuizTaxonsObservationsEnrichmentOutboxPort {
    suspend fun claim(): QuizTaxonsObservationsEnrichmentLease?
    suspend fun renew(lease: QuizTaxonsObservationsEnrichmentLease): Boolean
    suspend fun acknowledge(lease: QuizTaxonsObservationsEnrichmentLease): Boolean
    suspend fun retry(lease: QuizTaxonsObservationsEnrichmentLease): Int?
    suspend fun release(lease: QuizTaxonsObservationsEnrichmentLease)
}
