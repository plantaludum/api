package org.plantaludum.common.observability

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micrometer.observation.tck.TestObservationRegistry
import io.micrometer.observation.tck.TestObservationRegistryAssert.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.structuredLogger
import org.slf4j.MDC

class ObservedJobTest {

  private val log = structuredLogger(ObservedJobTest::class)
  private val registry = TestObservationRegistry.create().also {
    it.observationConfig().observationHandler(FakeTracing())
  }
  private lateinit var capture: LogCapture

  @BeforeEach
  fun install() {
    Observability.install(registry)
    capture = LogCapture(ObservedJobTest::class.java.name)
  }

  @AfterEach
  fun uninstall() {
    Observability.uninstall(registry)
    capture.close()
    MDC.clear()
  }

  @Test
  fun `a pass is one observation with its job and a success outcome`(): Unit = runBlocking {
    val result = observedJob("media-fill") { 7 }

    result shouldBe 7
    assertThat(registry).hasNumberOfObservationsEqualTo(1)
    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.JOB).that()
      .hasBeenStopped()
      .hasLowCardinalityKeyValue(ObservationNames.JOB_KEY, "media-fill")
      .hasLowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_SUCCESS)
      .hasLowCardinalityKeyValue(ObservationNames.WORKED_KEY, "true")
  }

  @Test
  fun `an idle pass is marked as such`(): Unit = runBlocking {
    observedJob("media-fill") { idle() }

    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.JOB).that()
      .hasLowCardinalityKeyValue(ObservationNames.WORKED_KEY, "false")
  }

  @Test
  fun `records of a pass carry the job and its trace, on every thread`(): Unit = runBlocking {
    observedJob("media-fill") {
      log.info { "start" }
      withContextIO {
        delay(5)
        log.info { "on io" }
      }
      log.info { "end" }
    }
    log.info { "after" }

    val traces = listOf("start", "on io", "end").map { message ->
      val context = capture.record(message).context
      context.shouldContain(LogFields.JOB, "media-fill")
      context[FakeTracing.TRACE_ID].shouldNotBeNull()
    }
    traces.distinct() shouldHaveSize 1
    capture.record("after").context.let {
      it.shouldNotContainKey(LogFields.JOB)
      it.shouldNotContainKey(FakeTracing.TRACE_ID)
    }
  }

  @Test
  fun `two passes have two traces`(): Unit = runBlocking {
    observedJob("media-fill") { log.info { "first" } }
    observedJob("media-fill") { log.info { "second" } }

    assertThat(registry).hasNumberOfObservationsEqualTo(2)
    capture.record("first").context[FakeTracing.TRACE_ID] shouldNotBe
      capture.record("second").context[FakeTracing.TRACE_ID]
  }

  @Test
  fun `a failing pass is recorded as a failure and throws the same exception`(): Unit = runBlocking {
    val thrown = shouldThrow<IllegalStateException> {
      observedJob("media-fill") {
        delay(5)
        error("boom")
      }
    }

    thrown.message shouldBe "boom"
    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.JOB).that()
      .hasBeenStopped()
      .hasLowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_FAILURE)
      .hasError()
  }

  @Test
  fun `a cancelled pass is recorded as cancelled, not as a failure`(): Unit = runBlocking {
    val started = CompletableDeferred<Unit>()
    val job = launch(Dispatchers.Default) {
      observedJob("media-fill") {
        started.complete(Unit)
        delay(60_000)
      }
    }
    started.await()
    job.cancelAndJoin()

    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.JOB).that()
      .hasBeenStopped()
      .hasLowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_CANCELLED)
      .doesNotHaveError()
  }

  @Test
  fun `without an installed registry a pass still runs and tags its records`(): Unit = runBlocking {
    Observability.uninstall(registry)

    observedJob("media-fill") { log.info { "quiet" } }

    assertThat(registry).doesNotHaveAnyObservation()
    capture.record("quiet").context.shouldContain(LogFields.JOB, "media-fill")
  }
}
