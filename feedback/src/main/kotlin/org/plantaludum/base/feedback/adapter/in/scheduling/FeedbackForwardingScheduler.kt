package org.plantaludum.base.feedback.adapter.`in`.scheduling

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.plantaludum.base.feedback.application.port.`in`.ForwardFeedback
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.observedJob
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.util.concurrent.atomic.AtomicBoolean

internal class FeedbackForwardingScheduler(
    private val forwarding: ForwardFeedback,
    private val idleDelayMillis: Long = 5_000,
) : AutoCloseable {
    private val log = structuredLogger(FeedbackForwardingScheduler::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                val worked = try {
                    observedJob(JOB) {
                        forwarding.forwardNext().also { worked -> if (!worked) idle() }
                    }
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                    false
                } catch (failure: Exception) {
                    log.atWarn {
                        message = "Feedback forwarding failed"
                        fields(LogFields.JOB to JOB, LogFields.ERROR_TYPE to failure.javaClass.simpleName)
                    }
                    false
                }
                if (!worked) delay(idleDelayMillis)
            }
        }
    }

    override fun close() = scope.cancel()

    private companion object {
        const val JOB = "feedback-forwarding"
    }
}
