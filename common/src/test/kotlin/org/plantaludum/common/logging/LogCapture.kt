package org.plantaludum.common.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

/** Collects the records of one logger, with their MDC and key-value pairs, for assertions. */
class LogCapture(loggerName: String) : AutoCloseable {

  private val logger = LoggerFactory.getLogger(loggerName) as Logger
  private val previousLevel = logger.level
  private val appender = ListAppender<ILoggingEvent>().also {
    it.start()
    logger.addAppender(it)
    logger.level = Level.DEBUG
  }

  val records: List<ILoggingEvent> get() = appender.list.toList()

  fun record(message: String): ILoggingEvent = records.single { it.formattedMessage == message }

  override fun close() {
    logger.detachAppender(appender)
    logger.level = previousLevel
  }
}

/** Fields passed with the statement itself. */
val ILoggingEvent.fields: Map<String, Any?>
  get() = keyValuePairs.orEmpty().associate { it.key to it.value }

/** Fields inherited from the request, the job or a `withLogContext` block. */
val ILoggingEvent.context: Map<String, String> get() = mdcPropertyMap
