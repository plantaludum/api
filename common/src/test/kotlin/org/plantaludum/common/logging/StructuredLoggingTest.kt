package org.plantaludum.common.logging

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.ext.withContextDefault
import org.plantaludum.common.ext.withContextIO
import org.slf4j.MDC

class StructuredLoggingTest {

  private val log = structuredLogger(StructuredLoggingTest::class)
  private lateinit var capture: LogCapture

  @BeforeEach
  fun startCapture() {
    capture = LogCapture(StructuredLoggingTest::class.java.name)
  }

  @AfterEach
  fun stopCapture() {
    capture.close()
    MDC.clear()
  }

  @Test
  fun `a field of the statement is an SLF4J key-value pair and the message stays constant`() {
    log.atWarn {
      message = "Enrichment batch failed"
      fields(LogFields.BATCH_ID to "b-42", LogFields.SPECIES to null)
    }

    val record = capture.record("Enrichment batch failed")
    record.fields shouldBe mapOf(LogFields.BATCH_ID to "b-42")
  }

  @Test
  fun `a scoped field is on every record of its block, after a suspension and a dispatcher switch`(): Unit =
    runBlocking {
      withLogContext(LogFields.BATCH_ID to "b-42") {
        log.info { "start" }
        delay(5)
        withContextIO { log.info { "on io" } }
        withContextDefault {
          delay(5)
          log.info { "on default" }
        }
      }

      listOf("start", "on io", "on default").forEach { message ->
        capture.record(message).context.shouldContain(LogFields.BATCH_ID, "b-42")
      }
    }

  @Test
  fun `a scoped field is gone after its block`(): Unit = runBlocking {
    withLogContext(LogFields.BATCH_ID to "b-42") { delay(5) }

    log.info { "after" }

    capture.record("after").context.shouldNotContainKey(LogFields.BATCH_ID)
  }

  // A `suspend` controller runs on the unconfined dispatcher: it resumes on the thread its block
  // ended on, inside the thread context of that block.
  @Test
  fun `a scoped field is gone after its block for a caller that resumes on the thread of the block`(): Unit =
    runBlocking(Dispatchers.Unconfined) {
      withLogContext(LogFields.BATCH_ID to "b-42") {
        withContextIO { delay(5) }
      }

      log.info { "after" }

      capture.record("after").context.shouldNotContainKey(LogFields.BATCH_ID)
    }

  @Test
  fun `a nested block adds its fields and gives them back alone`(): Unit = runBlocking {
    withLogContext(LogFields.BATCH_ID to "b-42") {
      withLogContext(LogFields.SPECIES to "Quercus robur") {
        delay(5)
        log.info { "inner" }
      }
      log.info { "outer" }
    }

    capture.record("inner").context.let {
      it.shouldContain(LogFields.BATCH_ID, "b-42")
      it.shouldContain(LogFields.SPECIES, "Quercus robur")
    }
    capture.record("outer").context.let {
      it.shouldContain(LogFields.BATCH_ID, "b-42")
      it.shouldNotContainKey(LogFields.SPECIES)
    }
  }

  @Test
  fun `a scoped field is gone after its block threw`(): Unit = runBlocking {
    shouldThrow<IllegalStateException> {
      withLogContext(LogFields.BATCH_ID to "b-42") {
        delay(5)
        error("boom")
      }
    }

    log.info { "after" }

    capture.record("after").context.shouldNotContainKey(LogFields.BATCH_ID)
  }

  @Test
  fun `a field declared before the block is kept inside and after it`(): Unit = runBlocking {
    MDC.put(LogFields.USER_ID, "u-1")

    withLogContext(LogFields.BATCH_ID to "b-42") { log.info { "inside" } }
    log.info { "after" }

    capture.record("inside").context.shouldContain(LogFields.USER_ID, "u-1")
    capture.record("after").context.shouldContain(LogFields.USER_ID, "u-1")
  }
}
