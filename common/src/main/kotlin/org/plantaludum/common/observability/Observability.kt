package org.plantaludum.common.observability

import io.micrometer.observation.ObservationRegistry

/**
 * Holds the [ObservationRegistry] that measures use cases and job passes.
 *
 * The registry is the no-op one until [install] is called, so code that runs without the
 * composition root (module tests, command line tools) records nothing and costs nothing.
 */
object Observability {

  @Volatile
  var registry: ObservationRegistry = ObservationRegistry.NOOP
    private set

  /** Called once by the composition root, before the first use case or job pass runs. */
  fun install(registry: ObservationRegistry) {
    this.registry = registry
  }

  /** Goes back to the no-op registry, unless a newer registry replaced [installed] meanwhile. */
  fun uninstall(installed: ObservationRegistry) {
    if (registry === installed) {
      registry = ObservationRegistry.NOOP
    }
  }
}
