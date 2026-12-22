package org.plantaludum.common.logging

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KLoggingEventBuilder
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.slf4j.MDCContext
import kotlinx.coroutines.withContext
import org.slf4j.MDC

/**
 * Logger for statements that carry their values as named fields:
 *
 * ```
 * private val log = structuredLogger(MyAdapter::class)
 *
 * log.atWarn {
 *   message = "Enrichment batch failed"
 *   fields(LogFields.BATCH_ID to batchId)
 *   cause = error
 * }
 * ```
 *
 * The message is constant text. Every value goes into a field.
 */
fun structuredLogger(owner: KClass<*>): KLogger =
  KotlinLogging.logger(getClassForLogging(owner.java).name)

/** Sets the fields of one log record. A field whose value is null is left out. */
fun KLoggingEventBuilder.fields(vararg fields: Pair<String, Any?>) {
  payload = fields.filter { it.second != null }.toMap()
}

/**
 * Runs [block] with [fields] attached to every log record it produces, including after a
 * suspension or a dispatcher switch. The fields are gone when the block ends.
 *
 * Use this instead of `MDC.put`, whose value is lost at the next suspension of a coroutine.
 */
suspend fun <T> withLogContext(
  vararg fields: Pair<String, Any?>,
  block: suspend CoroutineScope.() -> T,
): T = withMdc(currentMdc() + fields.toMdcEntries(), block = block)

/**
 * Runs [block] with [mdc] as its MDC and [context] as additional coroutine context, then gives
 * the caller its own MDC back.
 *
 * The MDC element comes before [context] on purpose. Elements are applied in order and undone
 * in reverse order. An observation element in [context] writes the trace identifiers into the
 * MDC when it is applied, so an MDC element applied after it would overwrite them.
 */
internal suspend fun <T> withMdc(
  mdc: Map<String, String>,
  context: CoroutineContext = EmptyCoroutineContext,
  block: suspend CoroutineScope.() -> T,
): T {
  val callerMdc = currentMdc()
  try {
    return withContext(MDCContext(mdc) + context, block)
  } finally {
    // A caller on the unconfined dispatcher (every `suspend` controller) resumes on the thread
    // the block ended on, while the thread context of the block is still applied there. Without
    // this line the caller would keep logging with the fields of the block.
    if (callerMdc.isEmpty()) MDC.clear() else MDC.setContextMap(callerMdc)
  }
}

internal fun currentMdc(): Map<String, String> = MDC.getCopyOfContextMap() ?: emptyMap()

internal fun Array<out Pair<String, Any?>>.toMdcEntries(): Map<String, String> =
  mapNotNull { (name, value) -> value?.let { name to it.toString() } }.toMap()
