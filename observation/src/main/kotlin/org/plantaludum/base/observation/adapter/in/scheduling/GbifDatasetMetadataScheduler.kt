package org.plantaludum.base.observation.adapter.`in`.scheduling

import arrow.core.getOrElse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.plantaludum.base.observation.application.port.`in`.RunDatasetInformationPass
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.observedJob
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs the dataset information pass every [period], from the moment the application is ready. The
 * first pass starts in its own coroutine, so the application serves requests without waiting for
 * GBIF. A failed pass is logged and the next one runs at the usual time: the datasets that were
 * not read stay due.
 */
internal class GbifDatasetMetadataScheduler(
    private val work: RunDatasetInformationPass,
    private val period: Duration,
) : AutoCloseable {

    private val log = structuredLogger(GbifDatasetMetadataScheduler::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean()

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                try {
                    observedJob(JOB) {
                        val pass = work.runPass().getOrElse { throw PassFailed(it.javaClass.simpleName) }
                        if (pass.idle) idle()
                        if (pass.failed > 0 || pass.withoutPublisher > 0) {
                            log.atWarn {
                                message = "Some datasets could not be read from GBIF and are read again later"
                                fields("datasets.failed" to pass.failed, "datasets.without_publisher" to pass.withoutPublisher)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                } catch (failure: Exception) {
                    log.atWarn {
                        message = "Dataset information pass failed"
                        fields(
                            LogFields.JOB to JOB,
                            LogFields.ERROR_TYPE to ((failure as? PassFailed)?.errorType ?: failure.javaClass.simpleName),
                        )
                    }
                }
                delay(period.toMillis())
            }
        }
    }

    override fun close() = scope.cancel()

    /** Carries a storage failure of the pass out of [observedJob], which records a failure only from an exception. */
    private class PassFailed(val errorType: String) : RuntimeException(errorType)

    private companion object {
        const val JOB = "gbif-dataset-metadata"
    }
}
