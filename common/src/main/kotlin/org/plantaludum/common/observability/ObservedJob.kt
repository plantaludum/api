package org.plantaludum.common.observability

import io.micrometer.observation.Observation
import kotlin.coroutines.cancellation.CancellationException
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.currentMdc
import org.plantaludum.common.logging.withMdc

/** One pass of a background job, as seen by the block given to [observedJob]. */
class JobPass internal constructor() {
  internal var worked = true
    private set

  /** Marks the pass as having found nothing to do, so that dashboards can leave it out. */
  fun idle() {
    worked = false
  }
}

/**
 * Runs one pass of the background job [name] as one observation: it is counted and timed, it
 * gets its own trace, and every log record it produces carries the job name and that trace.
 *
 * Wrap one pass, not the loop: the loop, its delays and its error handling stay in the caller.
 * An exception or a cancellation is recorded and thrown again unchanged.
 */
suspend fun <T> observedJob(name: String, block: suspend JobPass.() -> T): T {
  val observation = Observation.createNotStarted(ObservationNames.JOB, Observability.registry)
    .lowCardinalityKeyValue(ObservationNames.JOB_KEY, name)
    .start()
  val pass = JobPass()
  try {
    val result = withMdc(
      currentMdc() + (LogFields.JOB to name),
      currentObservationContext(observation),
    ) {
      pass.block()
    }
    observation.lowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_SUCCESS)
    return result
  } catch (cancellation: CancellationException) {
    observation.lowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_CANCELLED)
    throw cancellation
  } catch (failure: Throwable) {
    observation.error(failure)
    observation.lowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_FAILURE)
    throw failure
  } finally {
    observation.lowCardinalityKeyValue(ObservationNames.WORKED_KEY, pass.worked.toString())
    observation.stop()
  }
}
