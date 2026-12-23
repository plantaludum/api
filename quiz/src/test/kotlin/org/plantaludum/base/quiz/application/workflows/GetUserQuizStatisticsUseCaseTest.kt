package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidTimeZoneError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsLookupFailedError
import org.plantaludum.base.quiz.application.port.out.game.ReadUserQuizStatisticsPort
import org.plantaludum.base.quiz.application.workflows.game.GetUserQuizStatisticsUseCase
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class GetUserQuizStatisticsUseCaseTest {

    private class FakeStatistics(private val completed: List<Instant>) : ReadUserQuizStatisticsPort {
        var failWith: WorkflowError? = null
        var reads = 0

        override suspend fun countCompleted(userId: String): Either<WorkflowError, Int> {
            reads++
            return failWith?.let { Either.Left(it) } ?: Either.Right(completed.size)
        }

        override suspend fun findCompletedEndTimes(userId: String, from: Instant, toExclusive: Instant) =
            failWith?.let { Either.Left(it) }
                ?: Either.Right(completed.filter { !it.isBefore(from) && it.isBefore(toExclusive) })
    }

    private fun useCase(port: ReadUserQuizStatisticsPort, now: String) =
        GetUserQuizStatisticsUseCase(port, Clock.fixed(Instant.parse(now), ZoneOffset.UTC))

    private fun read(port: ReadUserQuizStatisticsPort, now: String, timeZone: String? = null) = runBlocking {
        (useCase(port, now).execute(GetUserQuizStatisticsQuery("user-1", timeZone)) as Either.Right).value
    }

    @Test
    fun `without a time zone the week is computed in UTC`() {
        val statistics = read(FakeStatistics(listOf(Instant.parse("2026-12-22T23:30:00Z"))), now = "2026-12-24T10:00:00Z")

        assertThat(statistics.completedGameCount).isEqualTo(1)
        assertThat(statistics.week.map { it.date }).isEqualTo((21..27).map { LocalDate.of(2026, 12, it) })
        assertThat(statistics.week.map { it.completedGameCount }).isEqualTo(listOf(0, 1, 0, 0, 0, 0, 0))
    }

    @Test
    fun `with a time zone a game counts on the date of that zone`() {
        val statistics = read(
            FakeStatistics(listOf(Instant.parse("2026-12-22T23:30:00Z"))), now = "2026-12-24T10:00:00Z", timeZone = "Europe/Paris",
        )

        assertThat(statistics.week.map { it.completedGameCount }).isEqualTo(listOf(0, 0, 1, 0, 0, 0, 0))
    }

    @Test
    fun `a game of an earlier week counts in the total and on no day`() {
        val statistics = read(FakeStatistics(listOf(Instant.parse("2026-12-20T18:00:00Z"))), now = "2026-12-24T10:00:00Z")

        assertThat(statistics.completedGameCount).isEqualTo(1)
        assertThat(statistics.week.map { it.completedGameCount }).isEqualTo(listOf(0, 0, 0, 0, 0, 0, 0))
    }

    @Test
    fun `a fixed offset is accepted`() {
        val statistics = read(
            FakeStatistics(listOf(Instant.parse("2026-12-22T23:30:00Z"))), now = "2026-12-24T10:00:00Z", timeZone = "+02:00",
        )

        assertThat(statistics.week.map { it.completedGameCount }).isEqualTo(listOf(0, 0, 1, 0, 0, 0, 0))
    }

    @Test
    fun `an unknown time zone is refused before any read, and its value is not quoted`() = runBlocking {
        val port = FakeStatistics(emptyList())

        val result = useCase(port, "2026-12-24T10:00:00Z").execute(GetUserQuizStatisticsQuery("user-1", "Mars/Olympus"))

        val error = (result as Either.Left).value
        assertThat(error).isInstanceOf(InvalidTimeZoneError::class)
        assertThat(error.code).isEqualTo("INVALID_TIME_ZONE")
        assertThat(error.message.contains("Mars")).isEqualTo(false)
        assertThat(port.reads).isEqualTo(0)
    }

    @Test
    fun `a failing read is a typed application error`() = runBlocking {
        val port = FakeStatistics(emptyList()).apply { failWith = ServerError("db down") }

        val result = useCase(port, "2026-12-24T10:00:00Z").execute(GetUserQuizStatisticsQuery("user-1"))

        assertThat((result as Either.Left).value).isInstanceOf(UserQuizStatisticsLookupFailedError::class)
    }
}
