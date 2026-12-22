package org.plantaludum.base.server.observability

import io.micrometer.context.ContextRegistry
import io.micrometer.context.integration.Slf4jThreadLocalAccessor
import io.micrometer.observation.ObservationRegistry
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.observability.Observability
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Connects the measurements and the log records of the modules to the telemetry of the server.
 * The modules only know the facade in `common`. See `docs/observability.md`.
 */
@Configuration
class ObservabilityConfig {

  /** Gives the registry of the server to the use case and job observations of `common`. */
  @Bean
  fun observationRegistryInstallation(registry: ObservationRegistry): ObservationRegistryInstallation =
    ObservationRegistryInstallation(registry)

  /**
   * Sends the records of the Logback appender declared in `logback-spring.xml` to the
   * OpenTelemetry SDK. The appender keeps the records logged before this call and replays them.
   */
  @Bean
  @ConditionalOnProperty(EXPORT_ENABLED, havingValue = "true")
  fun logExportInstallation(openTelemetry: OpenTelemetry): InitializingBean =
    InitializingBean { OpenTelemetryAppender.install(openTelemetry) }

  companion object {
    const val EXPORT_ENABLED = "plantaludum.observability.export.enabled"

    init {
      // A `suspend` controller resumes on the thread of the last dispatcher it went through.
      // Spring restores there what is registered here, so the caller identity stays on the
      // records of the controller itself.
      ContextRegistry.getInstance()
        .registerThreadLocalAccessor(Slf4jThreadLocalAccessor(LogFields.USER_ID))
    }
  }
}

class ObservationRegistryInstallation(
  private val registry: ObservationRegistry,
) : DisposableBean {

  init {
    Observability.install(registry)
  }

  override fun destroy() {
    Observability.uninstall(registry)
  }
}
