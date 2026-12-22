package org.plantaludum.base.observation.adapter.out.gbif

import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.micrometer.observation.Observation
import kotlinx.coroutines.CancellationException
import org.plantaludum.common.observability.Observability

/**
 * Ktor client plugin that measures every call to GBIF as one `http.client.requests` observation,
 * the name Spring gives to the calls of its own HTTP clients.
 *
 * The labels are the client name, the HTTP method, the status and an outcome. The URL is left
 * out on purpose: its path and query hold taxon keys and download keys, which would create one
 * time series per value.
 *
 * Install it before `HttpTimeout`, so that a request that times out is measured too.
 */
internal val GbifCallObservation = createClientPlugin("GbifCallObservation") {
  on(Send) { request ->
    // Read at each call: the registry is installed after the client is built.
    val observation = Observation.createNotStarted(HTTP_CLIENT_REQUESTS, Observability.registry)
      .lowCardinalityKeyValue(CLIENT_NAME_KEY, GBIF_CLIENT_NAME)
      .lowCardinalityKeyValue(METHOD_KEY, request.method.value)
      .start()
    try {
      val call = proceed(request)
      val status = call.response.status.value
      observation.lowCardinalityKeyValue(STATUS_KEY, status.toString())
      observation.lowCardinalityKeyValue(OUTCOME_KEY, outcomeOf(status))
      call
    } catch (cancellation: CancellationException) {
      // The caller gave up: not a failure of GBIF, so no error on the observation.
      observation.lowCardinalityKeyValue(STATUS_KEY, NO_RESPONSE)
      observation.lowCardinalityKeyValue(OUTCOME_KEY, OUTCOME_UNKNOWN)
      throw cancellation
    } catch (failure: Throwable) {
      observation.lowCardinalityKeyValue(STATUS_KEY, NO_RESPONSE)
      observation.lowCardinalityKeyValue(OUTCOME_KEY, OUTCOME_UNKNOWN)
      observation.error(failure)
      throw failure
    } finally {
      observation.stop()
    }
  }
}

private fun outcomeOf(status: Int): String = when (status / 100) {
  1 -> "INFORMATIONAL"
  2 -> "SUCCESS"
  3 -> "REDIRECTION"
  4 -> "CLIENT_ERROR"
  5 -> "SERVER_ERROR"
  else -> OUTCOME_UNKNOWN
}

internal const val HTTP_CLIENT_REQUESTS = "http.client.requests"
internal const val GBIF_CLIENT_NAME = "gbif"
internal const val CLIENT_NAME_KEY = "client.name"
internal const val METHOD_KEY = "method"
internal const val STATUS_KEY = "status"
internal const val OUTCOME_KEY = "outcome"

/** Status label of a call that got no response: a timeout or a connection failure. */
internal const val NO_RESPONSE = "IO_ERROR"
private const val OUTCOME_UNKNOWN = "UNKNOWN"
