package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.plantaludum.base.quiz.application.port.`in`.DeliverQuizTaxonsObservationsEnrichment
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentPort
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger

internal class DeliverQuizTaxonsObservationsEnrichmentUseCase(
    private val outbox: QuizTaxonsObservationsEnrichmentOutboxPort,
    private val receiver: QuizTaxonsObservationsEnrichmentPort,
) : DeliverQuizTaxonsObservationsEnrichment {
    private val log = structuredLogger(DeliverQuizTaxonsObservationsEnrichmentUseCase::class)

    override suspend fun deliverNext(): Boolean {
        val lease = outbox.claim() ?: return false
        try {
            val result = coroutineScope {
                val delivery = async { receiver.accept(lease.sourceId, lease.triggerType, lease.taxonIds) }
                val heartbeat = launch {
                    while (true) {
                        delay(20_000)
                        if (!outbox.renew(lease)) {
                            delivery.cancel()
                            return@launch
                        }
                    }
                }
                try {
                    delivery.await()
                } finally {
                    heartbeat.cancel()
                }
            }
            if (result is Either.Right && result.value == lease.sourceId) {
                outbox.acknowledge(lease)
            } else {
                val failures = outbox.retry(lease)
                if (failures != null && failures >= 5) {
                    log.atWarn {
                        message = "Quiz enrichment delivery still pending after failures"
                        fields("quiz.id" to lease.quizId, "failures" to failures)
                    }
                }
            }
            return true
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                try {
                    outbox.release(lease)
                } catch (_: Exception) {
                    log.atWarn {
                        message = "Quiz enrichment outbox lease could not be released; it will expire"
                        fields("quiz.id" to lease.quizId)
                    }
                }
            }
            throw cancelled
        }
    }
}
