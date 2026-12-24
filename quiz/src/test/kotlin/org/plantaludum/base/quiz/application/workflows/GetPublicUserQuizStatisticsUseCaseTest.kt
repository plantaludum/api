package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidTimeZoneError
import org.plantaludum.base.quiz.application.port.`in`.UserProfileNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDtoOut
import org.plantaludum.base.quiz.application.workflows.game.GetPublicUserQuizStatisticsUseCase
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UsernamesRetrievedEvent
import org.plantaludum.common.application.error.ApplicationError

class GetPublicUserQuizStatisticsUseCaseTest {

    private class FakeProfiles(private val known: Map<String, String>) : UserProfileApi {
        var failWith: ApplicationError? = null
        val asked = mutableListOf<Set<String>>()

        override suspend fun getUsernames(query: GetUsernamesQuery): Either<ApplicationError, UsernamesRetrievedEvent> {
            asked += query.userIds
            return failWith?.let { Either.Left(it) }
                ?: Either.Right(UsernamesRetrievedEvent(known.filterKeys { it in query.userIds }))
        }

        override suspend fun findUserIdsByName(query: FindUserIdsByNameQuery): Either<ApplicationError, UserIdsFoundEvent> =
            error("not used by the statistics")
    }

    private class FakeStatistics(
        private val answer: Either<ApplicationError, UserQuizStatisticsDtoOut> = Either.Right(STATISTICS),
    ) : GetUserQuizStatistics {
        val queries = mutableListOf<GetUserQuizStatisticsQuery>()

        override suspend fun execute(query: GetUserQuizStatisticsQuery): Either<ApplicationError, UserQuizStatisticsDtoOut> {
            queries += query
            return answer
        }
    }

    private val profiles = FakeProfiles(mapOf("flora-0001" to "flora_montana"))

    @Test
    fun `a user with a profile gets the statistics of the existing read, with the time zone unchanged`(): Unit = runBlocking {
        val statistics = FakeStatistics()

        val result = GetPublicUserQuizStatisticsUseCase(profiles, statistics)
            .execute(GetPublicUserQuizStatisticsQuery("flora-0001", "Asia/Tokyo"))

        assertThat(result).isEqualTo(Either.Right(STATISTICS))
        assertThat(profiles.asked).isEqualTo(listOf(setOf("flora-0001")))
        assertThat(statistics.queries).isEqualTo(listOf(GetUserQuizStatisticsQuery("flora-0001", "Asia/Tokyo")))
    }

    @Test
    fun `without a time zone the existing read receives none`(): Unit = runBlocking {
        val statistics = FakeStatistics()

        GetPublicUserQuizStatisticsUseCase(profiles, statistics).execute(GetPublicUserQuizStatisticsQuery("flora-0001"))

        assertThat(statistics.queries).isEqualTo(listOf(GetUserQuizStatisticsQuery("flora-0001", null)))
    }

    @Test
    fun `a user without a profile is not found and their games are not read`(): Unit = runBlocking {
        val statistics = FakeStatistics()

        val result = GetPublicUserQuizStatisticsUseCase(profiles, statistics)
            .execute(GetPublicUserQuizStatisticsQuery("deleted-0001"))

        val error = (result as Either.Left).value
        assertThat(error).isInstanceOf(UserProfileNotFoundError::class)
        assertThat(error.code).isEqualTo("USER_PROFILE_NOT_FOUND")
        assertThat(error.message.contains("deleted-0001")).isEqualTo(false)
        assertThat(statistics.queries).isEqualTo(emptyList())
    }

    @Test
    fun `an id that is not a valid account id is not found`(): Unit = runBlocking {
        val statistics = FakeStatistics()

        val result = GetPublicUserQuizStatisticsUseCase(profiles, statistics)
            .execute(GetPublicUserQuizStatisticsQuery("a b"))

        assertThat((result as Either.Left).value).isInstanceOf(UserProfileNotFoundError::class)
        assertThat(statistics.queries).isEqualTo(emptyList())
    }

    @Test
    fun `profiles that cannot be read fail the request and the games are not read`(): Unit = runBlocking {
        val statistics = FakeStatistics()
        profiles.failWith = UserProfileLookupFailedError("db down")

        val result = GetPublicUserQuizStatisticsUseCase(profiles, statistics)
            .execute(GetPublicUserQuizStatisticsQuery("flora-0001"))

        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
        assertThat(statistics.queries).isEqualTo(emptyList())
    }

    @Test
    fun `an error of the existing read is passed through`(): Unit = runBlocking {
        val statistics = FakeStatistics(Either.Left(InvalidTimeZoneError("timeZone is not a known time zone identifier")))

        val result = GetPublicUserQuizStatisticsUseCase(profiles, statistics)
            .execute(GetPublicUserQuizStatisticsQuery("flora-0001", "Mars/Olympus"))

        assertThat((result as Either.Left).value).isInstanceOf(InvalidTimeZoneError::class)
    }

    private companion object {
        val STATISTICS = UserQuizStatisticsDtoOut(completedGameCount = 5, week = emptyList())
    }
}
