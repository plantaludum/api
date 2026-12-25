package org.plantaludum.base.feedback.adapter.`in`.scheduling

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldNotBe
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.feedback.application.port.`in`.ForwardFeedback
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.FakeTracing
import org.plantaludum.common.observability.ObservationNames
import org.plantaludum.common.observability.ObservationRecorder

class FeedbackForwardingSchedulerTest {

    private val log = structuredLogger(FeedbackForwardingSchedulerTest::class)
    private val observations = ObservationRecorder()
    private lateinit var capture: LogCapture

    @BeforeEach
    fun install() {
        observations.install()
        capture = LogCapture(FeedbackForwardingSchedulerTest::class.java.name)
    }

    @AfterEach
    fun uninstall() {
        observations.uninstall()
        capture.close()
    }

    @Test
    fun `each forwarding is one job pass with its own trace, and a failed one does not stop the loop`() {
        val passes = AtomicInteger()
        val forwarding = ForwardFeedback {
            val pass = passes.incrementAndGet()
            log.info { "pass $pass" }
            when (pass) {
                1, 3 -> true
                2 -> error("boom")
                else -> false
            }
        }

        FeedbackForwardingScheduler(forwarding, idleDelayMillis = 50).use {
            it.start()
            runBlocking { withTimeout(10_000) { while (jobPasses().size < 4) delay(20) } }
        }

        val firstFour = jobPasses().take(4)
        firstFour.map { it.labels[ObservationNames.JOB_KEY] }.distinct() shouldContainExactly listOf("feedback-forwarding")
        firstFour.map { it.labels[ObservationNames.OUTCOME_KEY] } shouldContainExactly
            listOf("success", "failure", "success", "success")
        firstFour.map { it.labels[ObservationNames.WORKED_KEY] } shouldContainExactly
            listOf("true", "true", "true", "false")

        val first = capture.record("pass 1").context
        val third = capture.record("pass 3").context
        first.shouldContain(LogFields.JOB, "feedback-forwarding")
        first[FakeTracing.TRACE_ID].shouldNotBeNull() shouldNotBe third[FakeTracing.TRACE_ID].shouldNotBeNull()
    }

    private fun jobPasses() = observations.stopped(ObservationNames.JOB)
}
