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
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.util.concurrent.atomic.AtomicBoolean

internal class QuizTaxonsObservationsEnrichmentScheduler(private val delivery: DeliverQuizTaxonsObservationsEnrichment) : AutoCloseable {
    private val log by LoggerDelegate()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                val worked = try {
                    delivery.deliverNext()
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                    false
                } catch (failure: Exception) {
                    log.warn("Quiz enrichment delivery failed: {}", failure.javaClass.simpleName)
                    false
                }
                if (!worked) delay(1_000)
            }
        }
    }

    override fun close() = scope.cancel()
}
