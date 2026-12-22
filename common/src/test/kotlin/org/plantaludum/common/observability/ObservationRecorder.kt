package org.plantaludum.common.observability

import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationHandler
import io.micrometer.observation.ObservationRegistry
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An observation registry for tests: it keeps the labels of every stopped observation, in order,
 * and gives each root observation a trace as [FakeTracing] does. [install] it before the code
 * under test runs and [uninstall] it afterwards.
 */
class ObservationRecorder : ObservationHandler<Observation.Context> {

  data class Stopped(val name: String, val labels: Map<String, String>, val error: Throwable?)

  val registry: ObservationRegistry = ObservationRegistry.create().also {
    it.observationConfig().observationHandler(FakeTracing()).observationHandler(this)
  }

  private val recorded = CopyOnWriteArrayList<Stopped>()

  val stopped: List<Stopped> get() = recorded.toList()

  fun stopped(name: String): List<Stopped> = stopped.filter { it.name == name }

  fun install() = Observability.install(registry)

  fun uninstall() = Observability.uninstall(registry)

  override fun supportsContext(context: Observation.Context) = true

  override fun onStop(context: Observation.Context) {
    val labels = context.lowCardinalityKeyValues.associate { it.key to it.value }
    recorded += Stopped(context.name.orEmpty(), labels, context.error)
  }
}
