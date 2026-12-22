package org.plantaludum.base.user.adapter.`in`.scheduler

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.observability.FakeTracing
import org.plantaludum.common.observability.ObservationNames
import org.plantaludum.common.observability.ObservationRecorder

class UserProfileSyncSchedulerTest {

    private val log = structuredLogger(UserProfileSyncSchedulerTest::class)
    private val observations = ObservationRecorder()
    private lateinit var capture: LogCapture

    private val catchUps = AtomicInteger()
    private val sync = object : SyncUserProfiles {
        override suspend fun catchUp() {
            val run = catchUps.incrementAndGet()
            log.info { "catch-up $run" }
            if (run == 2) error("keycloak down")
        }

        override suspend fun reconcile() {
            log.info { "reconcile" }
        }
    }

    @BeforeEach
    fun install() {
        observations.install()
        capture = LogCapture(UserProfileSyncSchedulerTest::class.java.name)
    }

    @AfterEach
    fun uninstall() {
        observations.uninstall()
        capture.close()
    }

    @Test
    fun `each run is one job pass with its own trace, and a failed run is swallowed as before`() {
        val scheduler = UserProfileSyncScheduler(sync)

        scheduler.pollEvents()
        scheduler.pollEvents()
        scheduler.pollEvents()
        scheduler.periodicReconciliation()

        val passes = observations.stopped(ObservationNames.JOB)
        passes.map { it.labels[ObservationNames.JOB_KEY] } shouldContainExactly listOf(
            "profile-sync.catch-up", "profile-sync.catch-up", "profile-sync.catch-up", "profile-sync.reconciliation",
        )
        passes.map { it.labels[ObservationNames.OUTCOME_KEY] } shouldContainExactly
            listOf("success", "failure", "success", "success")
        catchUps.get() shouldBe 3

        val first = capture.record("catch-up 1").context
        val third = capture.record("catch-up 3").context
        first.shouldContain(LogFields.JOB, "profile-sync.catch-up")
        first[FakeTracing.TRACE_ID].shouldNotBeNull() shouldNotBe third[FakeTracing.TRACE_ID].shouldNotBeNull()
        capture.record("reconcile").context.shouldContain(LogFields.JOB, "profile-sync.reconciliation")
    }
}
