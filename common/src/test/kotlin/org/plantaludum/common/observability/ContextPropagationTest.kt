package org.plantaludum.common.observability

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.observation.Observation
import io.micrometer.observation.tck.TestObservationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.ext.withContextDefault
import org.plantaludum.common.ext.withContextIO
import org.slf4j.MDC

class ContextPropagationTest {

  private val registry = TestObservationRegistry.create()

  @AfterEach
  fun clearMdc() {
    MDC.clear()
  }

  @Test
  fun `an MDC field survives a dispatcher switch and a suspension`() {
    MDC.put("user.id", "u-1")

    runBlocking {
      withContextIO {
        MDC.get("user.id") shouldBe "u-1"
        delay(5)
        MDC.get("user.id") shouldBe "u-1"
      }
      withContextDefault {
        delay(5)
        MDC.get("user.id") shouldBe "u-1"
      }
    }
  }

  @Test
  fun `the current observation survives a dispatcher switch and a suspension`() {
    val observation = Observation.start("test", registry)

    observation.openScope().use {
      runBlocking {
        withContextIO {
          registry.currentObservation shouldBe observation
          delay(5)
          registry.currentObservation shouldBe observation
        }
        withContextDefault {
          delay(5)
          registry.currentObservation shouldBe observation
        }
      }
    }
    observation.stop()
  }

  @Test
  fun `a worker thread keeps nothing once the block has left it`() {
    MDC.put("user.id", "u-1")
    val observation = Observation.start("test", registry)

    observation.openScope().use {
      runBlocking { withContextIO { delay(5) } }
    }
    observation.stop()
    MDC.clear()

    runBlocking {
      withContextIO {
        MDC.get("user.id").shouldBeNull()
        registry.currentObservation.shouldBeNull()
      }
    }
  }
}
