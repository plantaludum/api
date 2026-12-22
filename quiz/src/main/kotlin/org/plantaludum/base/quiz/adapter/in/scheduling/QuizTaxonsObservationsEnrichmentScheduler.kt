package org.plantaludum.base.quiz.adapter.`in`.scheduling

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.plantaludum.base.quiz.application.port.`in`.DeliverQuizTaxonsObservationsEnrichment
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.observedJob
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.util.concurrent.atomic.AtomicBoolean

internal class QuizTaxonsObservationsEnrichmentScheduler(private val delivery: DeliverQuizTaxonsObservationsEnrichment) : AutoCloseable {
    private val log = structuredLogger(QuizTaxonsObservationsEnrichmentScheduler::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                val worked = try {
                    observedJob(JOB) {
                        delivery.deliverNext().also { worked -> if (!worked) idle() }
                    }
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                    false
                } catch (failure: Exception) {
                    log.atWarn {
                        message = "Quiz enrichment delivery failed"
                        fields(LogFields.JOB to JOB, LogFields.ERROR_TYPE to failure.javaClass.simpleName)
                    }
                    false
                }
                if (!worked) delay(1_000)
            }
        }
    }

    override fun close() = scope.cancel()

    private companion object {
        const val JOB = "quiz-enrichment-delivery"
    }
}
