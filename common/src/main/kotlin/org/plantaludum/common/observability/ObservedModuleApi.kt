package org.plantaludum.common.observability

import arrow.core.Either
import io.micrometer.observation.Observation
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.intercepted
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.coroutines.resumeWithException
import kotlin.reflect.KClass
import kotlinx.coroutines.Dispatchers
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.currentMdc
import org.plantaludum.common.logging.withMdc
import org.slf4j.MDC

/**
 * Returns [api] behind a proxy of the interface [type] that measures every call as one use case:
 * an observation named [ObservationNames.USE_CASE], labelled with the module, the interface, the
 * method and the outcome. The module and the use case are also attached to the log records
 * produced during the call.
 *
 * The proxy returns what the method returns and throws what it throws.
 */
internal fun <T : Any> observedModuleApi(type: KClass<T>, api: T): T {
  require(type.java.isInterface) {
    "A module API is registered under its interface, ${type.qualifiedName} is not one"
  }
  val proxy = Proxy.newProxyInstance(
    type.java.classLoader,
    arrayOf(type.java),
    UseCaseObservationHandler(type, api),
  )
  return type.java.cast(proxy)
}

private class UseCaseObservationHandler(
  type: KClass<*>,
  private val target: Any,
) : InvocationHandler {

  private val module = moduleOf(type)
  private val api = type.simpleName ?: type.java.name

  override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
    val arguments = args ?: emptyArray()
    if (method.declaringClass == Any::class.java) {
      return when (method.name) {
        "equals" -> proxy === arguments[0]
        "hashCode" -> System.identityHashCode(proxy)
        else -> "Observed($target)"
      }
    }
    @Suppress("UNCHECKED_CAST")
    val continuation = arguments.lastOrNull() as? Continuation<Any?>
      ?: return observeBlocking(method.name) { method.invokeUnwrapped(target, arguments) }

    val call: suspend () -> Any? = {
      observe(method.name) {
        suspendCoroutineUninterceptedOrReturn { targetContinuation ->
          val targetArguments = arguments.copyOf()
          targetArguments[targetArguments.lastIndex] = targetContinuation
          method.invokeUnwrapped(target, targetArguments)
        }
      }
    }
    return try {
      call.startCoroutineUninterceptedOrReturn(continuation)
    } catch (unchecked: RuntimeException) {
      throw unchecked
    } catch (error: Error) {
      throw error
    } catch (checked: Throwable) {
      // A JDK proxy wraps a checked exception that its interface method does not declare, and a
      // Kotlin method declares none. The exception therefore goes to the caller through the
      // continuation. It is resumed from another thread because a continuation must not be
      // resumed in the stack frame that is about to return COROUTINE_SUSPENDED.
      Dispatchers.Default.dispatch(EmptyCoroutineContext) {
        continuation.intercepted().resumeWithException(checked)
      }
      COROUTINE_SUSPENDED
    }
  }

  private suspend fun observe(useCase: String, call: suspend () -> Any?): Any? {
    val observation = start(useCase)
    try {
      val result = withMdc(mdcOf(useCase), currentObservationContext(observation)) { call() }
      observation.recordResult(result)
      return result
    } catch (cancellation: CancellationException) {
      observation.recordOutcome(ObservationNames.OUTCOME_CANCELLED, ObservationNames.NO_FAILURE)
      throw cancellation
    } catch (failure: Throwable) {
      observation.recordThrown(failure)
      throw failure
    } finally {
      observation.stop()
    }
  }

  private fun observeBlocking(useCase: String, call: () -> Any?): Any? {
    val observation = start(useCase)
    val callerMdc = MDC.getCopyOfContextMap()
    MDC.setContextMap(mdcOf(useCase))
    try {
      val result = observation.openScope().use { call() }
      observation.recordResult(result)
      return result
    } catch (failure: Throwable) {
      observation.recordThrown(failure)
      throw failure
    } finally {
      if (callerMdc == null) MDC.clear() else MDC.setContextMap(callerMdc)
      observation.stop()
    }
  }

  private fun start(useCase: String): Observation =
    Observation.createNotStarted(ObservationNames.USE_CASE, Observability.registry)
      .lowCardinalityKeyValue(ObservationNames.MODULE_KEY, module)
      .lowCardinalityKeyValue(ObservationNames.API_KEY, api)
      .lowCardinalityKeyValue(ObservationNames.USE_CASE_KEY, useCase)
      .start()

  private fun mdcOf(useCase: String): Map<String, String> =
    currentMdc() + (LogFields.MODULE to module) + (LogFields.USE_CASE to useCase)
}

private fun Observation.recordResult(result: Any?) {
  if (result is Either.Left<*>) {
    recordOutcome(ObservationNames.OUTCOME_FAILURE, classNameOf(result.value))
  } else {
    recordOutcome(ObservationNames.OUTCOME_SUCCESS, ObservationNames.NO_FAILURE)
  }
}

private fun Observation.recordThrown(failure: Throwable) {
  error(failure)
  recordOutcome(ObservationNames.OUTCOME_FAILURE, classNameOf(failure))
}

private fun Observation.recordOutcome(outcome: String, failure: String) {
  lowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, outcome)
  lowCardinalityKeyValue(ObservationNames.FAILURE_KEY, failure)
}

/** The class name only: a message may hold identifiers or free text, which no label may. */
private fun classNameOf(value: Any?): String =
  value?.let { it::class.simpleName ?: it.javaClass.name } ?: "null"

private fun Method.invokeUnwrapped(target: Any, arguments: Array<Any?>): Any? =
  try {
    invoke(target, *arguments)
  } catch (wrapper: InvocationTargetException) {
    throw wrapper.targetException
  }

private const val MODULE_PACKAGE_PREFIX = "org.plantaludum.base."

/** `org.plantaludum.base.quiz.application.port.in.QuizApi` belongs to the module `quiz`. */
private fun moduleOf(type: KClass<*>): String {
  val packageName = type.java.packageName
  return if (packageName.startsWith(MODULE_PACKAGE_PREFIX)) {
    packageName.removePrefix(MODULE_PACKAGE_PREFIX).substringBefore('.')
  } else {
    packageName
  }
}
