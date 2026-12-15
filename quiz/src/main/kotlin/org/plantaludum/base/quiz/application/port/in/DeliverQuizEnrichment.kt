package org.plantaludum.base.quiz.application.port.`in`

internal fun interface DeliverQuizEnrichment {
    suspend fun deliverNext(): Boolean
}
