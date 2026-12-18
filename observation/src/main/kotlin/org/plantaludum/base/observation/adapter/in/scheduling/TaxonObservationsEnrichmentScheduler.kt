package org.plantaludum.base.observation.adapter.`in`.scheduling

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One coroutine per lane, so that a long transfer or import never delays the rapid lane or the
 * remote polling. A failed pass is logged and tried again: all progress is durable in the database.
 */
internal class TaxonObservationsEnrichmentScheduler(
    private val lanes: List<Lane>,
) : AutoCloseable {
    data class Lane(val name: String, val idleMillis: Long, val work: RunTaxonObservationsEnrichment)

    private val log by LoggerDelegate()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        lanes.forEach { lane ->
            scope.launch {
                while (isActive) {
                    val worked = try {
                        lane.work.processNext()
                    } catch (cancelled: CancellationException) {
                        if (!isActive) throw cancelled
                        false
                    } catch (failure: Exception) {
                        log.warn("Quiz enrichment lane {} failed: {}", lane.name, failure.javaClass.simpleName)
                        false
                    }
                    if (!worked) delay(lane.idleMillis)
                }
            }
        }
    }

    override fun close() = scope.cancel()
}
