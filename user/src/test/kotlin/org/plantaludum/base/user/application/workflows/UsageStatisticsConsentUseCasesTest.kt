package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.`in`.GetUsageStatisticsConsentQuery
import org.plantaludum.base.user.application.port.`in`.RecordUsageStatisticsConsentCommand
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentDtoOut
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentStatus
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.workflow.ServerError
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class UsageStatisticsConsentUseCasesTest {

    private val t0 = Instant.parse("2026-12-23T10:00:00Z")
    private val alice = "aaaaaaaa-0000-0000-0000-000000000001"
    private val bob = "bbbbbbbb-0000-0000-0000-000000000002"

    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?) = this
        override fun instant() = now
    }

    private val clock = MutableClock(t0)
    private val consents = FakeUsageStatisticsConsentPort()
    private val get = GetUsageStatisticsConsentUseCase(consents)
    private val record = RecordUsageStatisticsConsentUseCase(consents, clock)

    private fun read(userId: String): UsageStatisticsConsentDtoOut =
        runBlocking { (get.execute(GetUsageStatisticsConsentQuery(userId)) as Either.Right).value }

    private fun write(userId: String, accepted: Boolean): UsageStatisticsConsentDtoOut =
        runBlocking { (record.execute(RecordUsageStatisticsConsentCommand(userId, accepted)) as Either.Right).value }

    @Test
    fun `an account that never answered reads as not answered, without a time`() {
        assertThat(read(alice)).isEqualTo(UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.NOT_ANSWERED, null))
    }

    @Test
    fun `a recorded answer is returned with the server time and read back the same`() {
        val stored = write(alice, accepted = true)

        assertThat(stored).isEqualTo(UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.ACCEPTED, t0))
        assertThat(read(alice)).isEqualTo(stored)
    }

    @Test
    fun `a changed answer replaces the previous one with a later time`() {
        write(alice, accepted = true)
        clock.now = t0.plusSeconds(60)

        val stored = write(alice, accepted = false)

        assertThat(stored).isEqualTo(UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.REFUSED, t0.plusSeconds(60)))
        assertThat(read(alice)).isEqualTo(stored)
    }

    @Test
    fun `the same answer recorded twice succeeds twice and only moves the time`() {
        write(alice, accepted = false)
        clock.now = t0.plusSeconds(60)

        val second = write(alice, accepted = false)

        assertThat(second).isEqualTo(UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.REFUSED, t0.plusSeconds(60)))
        assertThat(consents.answers.size).isEqualTo(1)
    }

    @Test
    fun `the answer of an account is not the answer of another`() {
        write(alice, accepted = true)

        assertThat(read(bob).status).isEqualTo(UsageStatisticsConsentStatus.NOT_ANSWERED)
    }

    @Test
    fun `an invalid user id is a validation error that does not quote the id, and nothing is stored`() = runBlocking {
        val error = (record.execute(RecordUsageStatisticsConsentCommand("no", accepted = true)) as Either.Left).value

        assertThat(error).isInstanceOf(ApplicationError.Validation::class)
        assertThat(error.message.contains("no ")).isEqualTo(false)
        assertThat(consents.answers).isEmpty()
        val onRead = (get.execute(GetUsageStatisticsConsentQuery("no")) as Either.Left).value
        assertThat(onRead is ApplicationError.Validation).isEqualTo(true)
    }

    @Test
    fun `a storage failure is an unexpected error that names the error class only`() = runBlocking {
        consents.failWith = ServerError("duplicate key value (user_id)=($alice)")

        val onRead = (get.execute(GetUsageStatisticsConsentQuery(alice)) as Either.Left).value
        val onWrite = (record.execute(RecordUsageStatisticsConsentCommand(alice, accepted = true)) as Either.Left).value

        listOf(onRead, onWrite).forEach { error ->
            assertThat(error).isInstanceOf(ApplicationError.Unexpected::class)
            assertThat(error.message.contains(alice)).isEqualTo(false)
        }
        assertThat(consents.answers[alice]).isNull()
    }
}
