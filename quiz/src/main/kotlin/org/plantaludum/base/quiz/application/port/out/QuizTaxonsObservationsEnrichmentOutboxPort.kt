package org.plantaludum.base.quiz.application.port.out

import java.util.UUID

/**
 * One request to deliver. A quiz has one for its creation and one per edit that adds species.
 * [sourceId] and [triggerType] identify the request for the receiver.
 */
internal data class QuizTaxonsObservationsEnrichmentLease(
    val id: Long,
    val quizId: String,
    val sourceId: String,
    val triggerType: String,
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
