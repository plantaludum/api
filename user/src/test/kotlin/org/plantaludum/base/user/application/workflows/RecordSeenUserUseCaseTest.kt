package org.plantaludum.base.user.application.workflows

import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.common.workflow.ServerError
import java.time.Instant

class RecordSeenUserUseCaseTest {

    private val id = "3aa0309f-dcd5-4b6b-b4ce-9c57e3c15794"
    private val t0 = Instant.parse("2026-12-07T10:00:00Z")

    @Test
    fun `an unknown caller is written immediately from its token`() {
        val port = FakeUserProfilePort()
        RecordSeenUserUseCase(port).record(id, "instelce", t0)
        assertThat(port.rows[id]).isEqualTo(FakeUserProfilePort.Row("instelce", ProfileSource.JWT, t0))
    }

    @Test
    fun `an unchanged username does not touch the database again`() {
        val port = FakeUserProfilePort()
        val useCase = RecordSeenUserUseCase(port)
        useCase.record(id, "instelce", t0)
        useCase.record(id, "instelce", t0.plusSeconds(60))
        useCase.record(id, "instelce", t0.plusSeconds(120))
        assertThat(port.upsertCalls).isEqualTo(1)
    }

    @Test
    fun `a renamed caller with a fresh token is written before the response`() {
        val port = FakeUserProfilePort()
        val useCase = RecordSeenUserUseCase(port)
        useCase.record(id, "instelce", t0)
        useCase.record(id, "instelce-2", t0.plusSeconds(300))
        assertThat(port.rows[id]?.username).isEqualTo("instelce-2")
        assertThat(port.upsertCalls).isEqualTo(2)
    }

    @Test
    fun `a stale token issued before a newer mirrored value never writes the old name back`() {
        val port = FakeUserProfilePort()
        // The catch-up already mirrored the admin rename, read at t0 + 10 min.
        port.rows[id] = FakeUserProfilePort.Row("renamed-by-admin", ProfileSource.KEYCLOAK, t0.plusSeconds(600))
        RecordSeenUserUseCase(port).record(id, "old-name", t0)
        assertThat(port.rows[id]?.username).isEqualTo("renamed-by-admin")
    }

    @Test
    fun `a database failure is swallowed and retried on the next request`() {
        val port = FakeUserProfilePort().apply { failWith = ServerError("relation \"user_profile\" does not exist") }
        val useCase = RecordSeenUserUseCase(port)
        useCase.record(id, "instelce", t0) // must not throw: authentication never fails because of the mirror
        port.failWith = null
        useCase.record(id, "instelce", t0)
        assertThat(port.upsertCalls).isEqualTo(2)
        assertThat(port.rows[id]?.username).isEqualTo("instelce")
    }

    @Test
    fun `an exception thrown by the port is swallowed too`() {
        val port = object : org.plantaludum.base.user.application.port.out.UserProfilePort by FakeUserProfilePort() {
            override suspend fun upsert(
                profile: org.plantaludum.base.user.domain.UserProfile,
                source: ProfileSource,
                asOf: Instant,
                registeredAt: Instant?,
            ): arrow.core.Either<org.plantaludum.common.workflow.WorkflowError, Boolean> = throw IllegalStateException("boom")
        }
        RecordSeenUserUseCase(port).record(id, "instelce", t0)
    }

    @Test
    fun `invalid claims are ignored without any write`() {
        val port = FakeUserProfilePort()
        val useCase = RecordSeenUserUseCase(port)
        useCase.record(id, "   ", t0)
        useCase.record("short", "instelce", t0)
        assertThat(port.upsertCalls).isEqualTo(0)
        assertThat(port.rows[id]).isNull()
    }

    @Test
    fun `the memory is bounded`() {
        val port = FakeUserProfilePort()
        val useCase = RecordSeenUserUseCase(port, capacity = 2)
        val ids = (1..3).map { "user-0000000$it" }
        ids.forEach { useCase.record(it, "name", t0) }
        useCase.record(ids[0], "name", t0) // evicted, so checked against the database again
        assertThat(port.upsertCalls).isEqualTo(4)
    }

    @Test
    fun `a failed write is logged with the caller identifier and the error class, never the user name`() {
        LogCapture(RecordSeenUserUseCase::class.java.name).use { capture ->
            val port = FakeUserProfilePort().apply { failWith = ServerError("Key (username)=(instelce) already exists") }
            RecordSeenUserUseCase(port).record(id, "instelce", t0)

            val record = capture.record("Profile sync could not store a profile from its token")
            assertThat(record.fields).isEqualTo(
                mapOf<String, Any?>(LogFields.USER_ID to id, LogFields.ERROR_TYPE to "ServerError"),
            )
            assertThat("${record.formattedMessage} ${record.fields}".contains("instelce")).isEqualTo(false)
        }
    }
}
