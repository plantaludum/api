package org.plantaludum.base.observation.adapter.`in`.scheduling

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.FakeTracing
import org.plantaludum.common.observability.ObservationNames
import org.plantaludum.common.observability.ObservationRecorder

class TaxonObservationsEnrichmentSchedulerTest {

    private val log = structuredLogger(TaxonObservationsEnrichmentSchedulerTest::class)
    private val observations = ObservationRecorder()
    private lateinit var capture: LogCapture

    @BeforeEach
    fun install() {
        observations.install()
        capture = LogCapture(TaxonObservationsEnrichmentSchedulerTest::class.java.name)
    }

    @AfterEach
    fun uninstall() {
        observations.uninstall()
        capture.close()
    }

    @Test
    fun `each pass of a lane is one job pass with its own trace, and a failed pass does not stop the lane`() {
        val passes = AtomicInteger()
        val work = RunTaxonObservationsEnrichment {
            val pass = passes.incrementAndGet()
            log.info { "pass $pass" }
            when (pass) {
                1, 3 -> true
                2 -> error("boom")
                else -> false
            }
        }
        val scheduler = TaxonObservationsEnrichmentScheduler(
            listOf(TaxonObservationsEnrichmentScheduler.Lane("fast", idleMillis = 5, work)),
        )

        scheduler.use {
            it.start()
            runBlocking { withTimeout(5_000) { while (jobPasses().size < 4) delay(5) } }
        }

        val firstFour = jobPasses().take(4)
        firstFour.map { it.labels[ObservationNames.JOB_KEY] }.distinct() shouldContainExactly
            listOf("taxon-observations-enrichment.fast")
        firstFour.map { it.labels[ObservationNames.OUTCOME_KEY] } shouldContainExactly
            listOf("success", "failure", "success", "success")
        firstFour.map { it.labels[ObservationNames.WORKED_KEY] } shouldContainExactly
            listOf("true", "true", "true", "false")
        firstFour[1].error.shouldNotBeNull().message shouldBe "boom"

        val first = capture.record("pass 1").context
        val third = capture.record("pass 3").context
        first.shouldContain(LogFields.JOB, "taxon-observations-enrichment.fast")
        first[FakeTracing.TRACE_ID].shouldNotBeNull() shouldNotBe third[FakeTracing.TRACE_ID].shouldNotBeNull()
    }

    private fun jobPasses() = observations.stopped(ObservationNames.JOB)
}
