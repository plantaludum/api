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
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.observedJob
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One coroutine per lane, so that a long transfer or import never delays the rapid lane or the
 * remote polling. A failed pass is logged and tried again: all progress is durable in the database.
 *
 * Each pass of a lane is one measured job pass named after the lane, with its own trace.
 */
internal class TaxonObservationsEnrichmentScheduler(
    private val lanes: List<Lane>,
) : AutoCloseable {
    data class Lane(val name: String, val idleMillis: Long, val work: RunTaxonObservationsEnrichment)

    private val log = structuredLogger(TaxonObservationsEnrichmentScheduler::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        lanes.forEach { lane ->
            scope.launch {
                while (isActive) {
                    val worked = try {
                        observedJob("$JOB_PREFIX${lane.name}") {
                            lane.work.processNext().also { worked -> if (!worked) idle() }
                        }
                    } catch (cancelled: CancellationException) {
                        if (!isActive) throw cancelled
                        false
                    } catch (failure: Exception) {
                        log.atWarn {
                            message = "Enrichment lane failed"
                            fields(
                                LogFields.JOB to "$JOB_PREFIX${lane.name}",
                                LogFields.ERROR_TYPE to failure.javaClass.simpleName,
                            )
                        }
                        false
                    }
                    if (!worked) delay(lane.idleMillis)
                }
            }
        }
    }

    override fun close() = scope.cancel()

    private companion object {
        const val JOB_PREFIX = "taxon-observations-enrichment."
    }
}
