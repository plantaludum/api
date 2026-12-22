package org.plantaludum.base.server.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.turbo.TurboFilter
import ch.qos.logback.core.spi.FilterReply
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.Marker

/**
 * Lets one export failure of each exporter through per [intervalSeconds] and drops the others.
 *
 * While the collector is down, the metrics registry logs a warning with a stack trace at every
 * push, and the log exporter logs an error with a stack trace several times a minute. One line
 * per exporter and per interval is enough to know that export is failing. Declared in
 * `logback-spring.xml`.
 */
class ExportErrorThrottle : TurboFilter() {

  var intervalSeconds: Long = 300

  private val nextAllowedAt = EXPORTER_LOGGERS.associateWith { AtomicLong(0) }

  override fun decide(
    marker: Marker?,
    logger: Logger,
    level: Level,
    format: String?,
    params: Array<out Any?>?,
    throwable: Throwable?,
  ): FilterReply {
    // Level checks (`isWarnEnabled`) arrive with a null format and must not use up the allowance.
    if (format == null || !level.isGreaterOrEqual(Level.WARN)) return FilterReply.NEUTRAL
    val allowance = nextAllowedAt[logger.name] ?: return FilterReply.NEUTRAL
    val now = System.currentTimeMillis()
    val allowedAt = allowance.get()
    return if (now >= allowedAt && allowance.compareAndSet(allowedAt, now + intervalSeconds * 1000)) {
      FilterReply.NEUTRAL
    } else {
      FilterReply.DENY
    }
  }

  private companion object {
    val EXPORTER_LOGGERS = setOf(
      "io.micrometer.registry.otlp.OtlpMeterRegistry",
      "io.opentelemetry.exporter.internal.http.HttpExporter",
    )
  }
}
