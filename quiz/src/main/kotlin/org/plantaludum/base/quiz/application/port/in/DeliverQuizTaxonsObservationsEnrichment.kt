package org.plantaludum.base.quiz.application.port.`in`

internal fun interface DeliverQuizTaxonsObservationsEnrichment {
    suspend fun deliverNext(): Boolean
}
