package org.plantaludum.common.observability

import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationHandler
import java.util.concurrent.atomic.AtomicInteger
import org.slf4j.MDC

/**
 * Stands for the tracing bridge of the server: one trace per root observation, written to the
 * MDC while the observation is in scope and restored to the previous value when it leaves.
 */
class FakeTracing : ObservationHandler<Observation.Context> {

  private val traces = AtomicInteger()

  override fun supportsContext(context: Observation.Context) = true

  override fun onStart(context: Observation.Context) {
    val parentTrace = context.parentObservation?.contextView?.get<String>(TRACE)
    context.put(TRACE, parentTrace ?: "trace-${traces.incrementAndGet()}")
  }

  override fun onScopeOpened(context: Observation.Context) {
    val previous = ArrayDeque(context.getOrDefault(PREVIOUS, emptyList<String?>()))
    previous.addLast(MDC.get(TRACE_ID))
    context.put(PREVIOUS, previous.toList())
    MDC.put(TRACE_ID, context.getRequired<String>(TRACE))
  }

  override fun onScopeClosed(context: Observation.Context) {
    val previous = ArrayDeque(context.getRequired<List<String?>>(PREVIOUS))
    val restored = previous.removeLast()
    context.put(PREVIOUS, previous.toList())
    if (restored == null) MDC.remove(TRACE_ID) else MDC.put(TRACE_ID, restored)
  }

  companion object {
    const val TRACE_ID = "traceId"
    private const val TRACE = "test.trace"
    private const val PREVIOUS = "test.previous-trace"
  }
}
