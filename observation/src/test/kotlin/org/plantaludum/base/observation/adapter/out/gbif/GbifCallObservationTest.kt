package org.plantaludum.base.observation.adapter.out.gbif

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.observability.ObservationRecorder

class GbifCallObservationTest {

  private val observations = ObservationRecorder()

  @BeforeEach fun install() = observations.install()

  @AfterEach fun uninstall() = observations.uninstall()

  private fun client(engine: MockEngine) = HttpClient(engine) {
    install(GbifCallObservation)
    install(HttpTimeout) { requestTimeoutMillis = 100 }
  }

  private fun calls() = observations.stopped(HTTP_CLIENT_REQUESTS)

  @Test
  fun `a successful call is one observation with the client, the method, the status and the outcome`() {
    runBlocking {
      client(MockEngine { respond("{}", HttpStatusCode.OK) }).use {
        it.get("https://api.gbif.test/v1/occurrence/search?taxonKey=3W7ZK&limit=20")
      }
    }

    calls().shouldHaveSize(1)
    calls().single().labels shouldBe mapOf(
      "client.name" to "gbif", "method" to "GET", "status" to "200", "outcome" to "SUCCESS",
    )
  }

  @Test
  fun `an error status is one observation with that status`() {
    runBlocking {
      client(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }).use {
        it.post("https://api.gbif.test/v1/occurrence/download/request")
      }
    }

    calls().single().labels shouldBe mapOf(
      "client.name" to "gbif", "method" to "POST", "status" to "503", "outcome" to "SERVER_ERROR",
    )
  }

  @Test
  fun `a timeout is one observation without a status`() {
    runBlocking {
      client(MockEngine { delay(5_000); respond("{}") }).use {
        shouldThrow<HttpRequestTimeoutException> { it.get("https://api.gbif.test/v1/occurrence/0000123-DOWNLOAD") }
      }
    }

    calls().single().labels shouldBe mapOf(
      "client.name" to "gbif", "method" to "GET", "status" to "IO_ERROR", "outcome" to "UNKNOWN",
    )
  }

  @Test
  fun `no label holds a part of the URL`() {
    runBlocking {
      client(MockEngine { respond("{}") }).use {
        it.get("https://api.gbif.test/v1/occurrence/search?taxonKey=3W7ZK&limit=20")
      }
    }

    val rendered = calls().single().labels.toString()
    listOf("api.gbif.test", "occurrence", "3W7ZK", "taxonKey").forEach { rendered shouldNotContain it }
  }
}
