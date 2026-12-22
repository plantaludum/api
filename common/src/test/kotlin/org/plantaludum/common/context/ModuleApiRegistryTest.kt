package org.plantaludum.common.context

import arrow.core.left
import arrow.core.right
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.observation.tck.TestObservationRegistry
import io.micrometer.observation.tck.TestObservationRegistryAssert.assertThat
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.sample.application.port.`in`.SampleApi
import org.plantaludum.base.sample.application.port.`in`.SampleApiImpl
import org.plantaludum.base.sample.application.port.`in`.SampleError
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.FakeTracing
import org.plantaludum.common.observability.Observability
import org.plantaludum.common.observability.ObservationNames
import org.slf4j.MDC

class ModuleApiRegistryTest {

  private val registry = TestObservationRegistry.create().also {
    it.observationConfig().observationHandler(FakeTracing())
  }
  private lateinit var capture: LogCapture
  private lateinit var registration: ModuleApiRegistration<SampleApi>
  private val target = SampleApiImpl()
  private val api: SampleApi get() = ModuleApiRegistry.require(SampleApi::class)

  @BeforeEach
  fun register() {
    Observability.install(registry)
    capture = LogCapture(SampleApiImpl::class.java.name)
    registration = ModuleApiRegistry.register(SampleApi::class, target)
  }

  @AfterEach
  fun unregister() {
    registration.destroy()
    Observability.uninstall(registry)
    capture.close()
    MDC.clear()
  }

  @Test
  fun `a registered api is exposed until its registration is destroyed`() {
    api.shouldNotBeNull()

    registration.destroy()

    val error = shouldThrow<IllegalStateException> { ModuleApiRegistry.require(SampleApi::class) }
    error.message shouldBe "No module API registered for ${SampleApi::class.qualifiedName}"
  }

  @Test
  fun `destroying a registration does not remove a newer one`() {
    val newer = ModuleApiRegistry.register(SampleApi::class, SampleApiImpl())

    registration.destroy()

    ModuleApiRegistry.require(SampleApi::class).shouldNotBeNull()
    newer.destroy()
  }

  @Test
  fun `a call that suspends is one successful observation and returns the value of the target`(): Unit =
    runBlocking {
      val result = api.suspending("a")

      result shouldBe "a!".right()
      assertThat(registry).hasNumberOfObservationsEqualTo(1)
      assertUseCase("suspending", ObservationNames.OUTCOME_SUCCESS, ObservationNames.NO_FAILURE)
    }

  @Test
  fun `a call that returns without suspending is one successful observation`(): Unit = runBlocking {
    val result = api.immediate("a")

    result shouldBe "a!".right()
    assertThat(registry).hasNumberOfObservationsEqualTo(1)
    assertUseCase("immediate", ObservationNames.OUTCOME_SUCCESS, ObservationNames.NO_FAILURE)
  }

  @Test
  fun `a business error is a failure labelled with the error class and returned unchanged`(): Unit =
    runBlocking {
      val result = api.refusing()

      result shouldBe SampleError.NotFound("secret-id").left()
      assertThat(registry).hasNumberOfObservationsEqualTo(1)
      assertUseCase("refusing", ObservationNames.OUTCOME_FAILURE, "NotFound")
    }

  @Test
  fun `an exception thrown after a suspension is a failure and reaches the caller`(): Unit = runBlocking {
    val thrown = shouldThrow<IllegalArgumentException> { api.throwingAfterSuspension() }

    thrown.message shouldBe "late"
    assertThat(registry).hasNumberOfObservationsEqualTo(1)
    assertUseCase("throwingAfterSuspension", ObservationNames.OUTCOME_FAILURE, "IllegalArgumentException")
    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.USE_CASE).that().hasError()
  }

  @Test
  fun `an unchecked exception thrown before any suspension reaches the caller with its type and message`(): Unit =
    runBlocking(Dispatchers.Unconfined) {
      val thrown = shouldThrow<IllegalStateException> { api.throwingAtOnce() }

      thrown.message shouldBe target.unchecked.message
      assertUseCase("throwingAtOnce", ObservationNames.OUTCOME_FAILURE, "IllegalStateException")
    }

  @Test
  fun `a checked exception thrown before any suspension is not wrapped by the proxy`(): Unit =
    runBlocking {
      val thrown = shouldThrow<IOException> { api.throwingChecked() }

      thrown.message shouldBe "disk"
      assertThat(registry).hasNumberOfObservationsEqualTo(1)
      assertUseCase("throwingChecked", ObservationNames.OUTCOME_FAILURE, "IOException")
    }

  @Test
  fun `a cancelled call is one observation recorded as cancelled`(): Unit = runBlocking {
    val job = launch(Dispatchers.Default) { api.waiting() }
    target.waitingStarted.await()
    job.cancelAndJoin()

    assertThat(registry).hasNumberOfObservationsEqualTo(1)
    assertUseCase("waiting", ObservationNames.OUTCOME_CANCELLED, ObservationNames.NO_FAILURE)
    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.USE_CASE).that()
      .doesNotHaveError()
  }

  @Test
  fun `records of a call carry the module, the use case and one trace, and not afterwards`(): Unit =
    runBlocking {
      api.suspending("a")
      target.log.info { "after" }

      val traces = listOf("before", "on io").map { message ->
        val context = capture.record(message).context
        context.shouldContain(LogFields.MODULE, "sample")
        context.shouldContain(LogFields.USE_CASE, "suspending")
        context[FakeTracing.TRACE_ID].shouldNotBeNull()
      }
      traces.distinct().size shouldBe 1
      capture.record("after").context.let {
        it.shouldNotContainKey(LogFields.MODULE)
        it.shouldNotContainKey(LogFields.USE_CASE)
        it.shouldNotContainKey(FakeTracing.TRACE_ID)
      }
    }

  @Test
  fun `a default method of the interface is measured too`(): Unit = runBlocking {
    api.defaulted() shouldBe "default".right()

    assertUseCase("defaulted", ObservationNames.OUTCOME_SUCCESS, ObservationNames.NO_FAILURE)
  }

  @Test
  fun `without an installed registry a call still reaches the target`(): Unit = runBlocking {
    Observability.uninstall(registry)

    api.suspending("a") shouldBe "a!".right()
    assertThat(registry).doesNotHaveAnyObservation()
  }

  private fun assertUseCase(useCase: String, outcome: String, failure: String) {
    assertThat(registry).hasObservationWithNameEqualTo(ObservationNames.USE_CASE).that()
      .hasBeenStopped()
      .hasLowCardinalityKeyValue(ObservationNames.MODULE_KEY, "sample")
      .hasLowCardinalityKeyValue(ObservationNames.API_KEY, "SampleApi")
      .hasLowCardinalityKeyValue(ObservationNames.USE_CASE_KEY, useCase)
      .hasLowCardinalityKeyValue(ObservationNames.OUTCOME_KEY, outcome)
      .hasLowCardinalityKeyValue(ObservationNames.FAILURE_KEY, failure)
  }
}
