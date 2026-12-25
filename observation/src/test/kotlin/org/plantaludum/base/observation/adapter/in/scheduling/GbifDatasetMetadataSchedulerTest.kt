package org.plantaludum.base.observation.adapter.`in`.scheduling

import arrow.core.left
import arrow.core.right
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.DatasetInformationPass
import org.plantaludum.base.observation.application.port.`in`.RunDatasetInformationPass
import org.plantaludum.common.observability.ObservationNames
import org.plantaludum.common.observability.ObservationRecorder
import org.plantaludum.common.workflow.ServerError
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class GbifDatasetMetadataSchedulerTest {

    private val observations = ObservationRecorder()

    @BeforeEach fun install() = observations.install()

    @AfterEach fun uninstall() = observations.uninstall()

    private fun jobPasses() = observations.stopped(ObservationNames.JOB)

    @Test
    fun `each pass is one measured job pass, and a failed or throwing pass does not stop the job`() {
        val passes = AtomicInteger()
        val work = RunDatasetInformationPass {
            when (passes.incrementAndGet()) {
                1 -> DatasetInformationPass(marksChanged = 1, complete = 2, withoutPublisher = 0, failed = 0).right()
                2 -> ServerError("database down").left()
                3 -> error("boom")
                4 -> DatasetInformationPass(0, 0, 0, failed = 1).right()
                else -> DatasetInformationPass(0, 0, 0, 0).right()
            }
        }

        GbifDatasetMetadataScheduler(work, period = Duration.ofMillis(5)).use {
            it.start()
            it.start()
            runBlocking { withTimeout(5_000) { while (jobPasses().size < 5) delay(5) } }
        }

        val firstFive = jobPasses().take(5)
        firstFive.map { it.labels[ObservationNames.JOB_KEY] }.distinct() shouldContainExactly listOf("gbif-dataset-metadata")
        firstFive.map { it.labels[ObservationNames.OUTCOME_KEY] } shouldContainExactly
            listOf("success", "failure", "failure", "success", "success")
        firstFive.map { it.labels[ObservationNames.WORKED_KEY] } shouldContainExactly listOf("true", "true", "true", "true", "false")
    }

    @Test
    fun `nothing runs before the start, and the passes are spaced by the period`() {
        val passes = AtomicInteger()
        val scheduler = GbifDatasetMetadataScheduler({ passes.incrementAndGet(); DatasetInformationPass(0, 0, 0, 0).right() }, Duration.ofHours(1))

        scheduler.use {
            Thread.sleep(50)
            passes.get() shouldBe 0
            it.start()
            runBlocking { withTimeout(5_000) { while (passes.get() < 1) delay(5) } }
            Thread.sleep(50)
            passes.get() shouldBe 1
        }
    }
}
