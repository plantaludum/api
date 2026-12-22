package org.plantaludum.common.observability

import io.micrometer.observation.Observation
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.slf4j.MDCContext

/**
 * Coroutine context that carries the observability state of the calling thread: the MDC and the
 * current observation, which holds the trace. Add it to every `withContext` that changes
 * dispatcher, next to the security context.
 *
 * The MDC element comes first on purpose: see `withMdc` in `common.logging`.
 */
fun observabilityContext(): CoroutineContext =
  MDCContext() + currentObservationContext(ObservationThreadLocalAccessor.getInstance().value)

/** Makes [observation] the current one inside a coroutine. Empty when there is nothing to carry. */
internal fun currentObservationContext(observation: Observation?): CoroutineContext =
  if (observation == null || observation.isNoop) EmptyCoroutineContext
  else CurrentObservationElement(observation)

/** Makes [observation] the current one on every thread the coroutine runs on. */
private class CurrentObservationElement(
  private val observation: Observation,
) : AbstractCoroutineContextElement(Key), ThreadContextElement<Observation.Scope> {

  companion object Key : CoroutineContext.Key<CurrentObservationElement>

  override fun updateThreadContext(context: CoroutineContext): Observation.Scope =
    observation.openScope()

  override fun restoreThreadContext(context: CoroutineContext, oldState: Observation.Scope) {
    oldState.close()
  }
}
