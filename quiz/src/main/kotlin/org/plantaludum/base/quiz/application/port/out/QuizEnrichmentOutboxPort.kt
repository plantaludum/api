package org.plantaludum.base.quiz.application.port.out

import java.util.UUID

internal data class QuizEnrichmentLease(
    val quizId: String,
    val taxonIds: List<String>,
    val token: UUID,
)

internal interface QuizEnrichmentOutboxPort {
    suspend fun claim(): QuizEnrichmentLease?
    suspend fun renew(lease: QuizEnrichmentLease): Boolean
    suspend fun acknowledge(lease: QuizEnrichmentLease): Boolean
    suspend fun retry(lease: QuizEnrichmentLease): Int?
    suspend fun release(lease: QuizEnrichmentLease)
}
