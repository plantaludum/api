package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.OwnUserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.common.workflow.ServerError
import java.time.Instant

class UserProfileQueriesUseCaseTest {

    private val port = FakeUserProfilePort().apply {
        rows["aaaaaaaa-1"] = FakeUserProfilePort.Row("instelce", ProfileSource.SEED, Instant.EPOCH)
    }

    @Test
    fun `an empty id set returns an empty map without reading the mirror`() = runBlocking {
        port.failWith = ServerError("must not be called")
        val result = GetUsernamesUseCase(port).execute(GetUsernamesQuery(emptySet()))
        assertThat((result as Either.Right).value.usernames).isEqualTo(emptyMap())
    }

    @Test
    fun `unknown ids are simply absent`() = runBlocking {
        val result = GetUsernamesUseCase(port).execute(GetUsernamesQuery(setOf("aaaaaaaa-1", "unknown-1")))
        assertThat((result as Either.Right).value.usernames).isEqualTo(mapOf("aaaaaaaa-1" to "instelce"))
    }

    @Test
    fun `a failing mirror is a typed application error`() = runBlocking {
        port.failWith = ServerError("db down")
        val result = FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("inst"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `the own profile is a member since the registration date when it is known`() = runBlocking {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        port.rows["aaaaaaaa-3"] = FakeUserProfilePort.Row(
            "instelce", ProfileSource.KEYCLOAK, Instant.parse("2026-06-02T08:00:00Z"), registeredAt = registeredAt,
        )
        val result = GetOwnUserProfileUseCase(port).execute(GetOwnUserProfileQuery("aaaaaaaa-3", "token-name"))
        assertThat((result as Either.Right).value)
            .isEqualTo(OwnUserProfileDtoOut("aaaaaaaa-3", "instelce", registeredAt))
    }

    @Test
    fun `the own profile is a member since the first record when the registration date is unknown`() = runBlocking {
        val firstRecordedAt = Instant.parse("2026-06-02T08:00:00Z")
        port.rows["aaaaaaaa-3"] = FakeUserProfilePort.Row("instelce", ProfileSource.JWT, firstRecordedAt)
        val result = GetOwnUserProfileUseCase(port).execute(GetOwnUserProfileQuery("aaaaaaaa-3", "instelce"))
        assertThat((result as Either.Right).value.memberSince).isEqualTo(firstRecordedAt)
    }

    @Test
    fun `the own profile without a row carries the username of the token and no date`() = runBlocking {
        val result = GetOwnUserProfileUseCase(port).execute(GetOwnUserProfileQuery("unknown-1", "token-name"))
        assertThat((result as Either.Right).value).isEqualTo(OwnUserProfileDtoOut("unknown-1", "token-name", null))
    }

    @Test
    fun `an own profile that cannot be read is a typed application error`() = runBlocking {
        port.failWith = ServerError("db down")
        val result = GetOwnUserProfileUseCase(port).execute(GetOwnUserProfileQuery("aaaaaaaa-1", "instelce"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `a blank term matches nobody`() = runBlocking {
        val result = FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("  "))
        assertThat(result).isEqualTo(Either.Right(UserIdsFoundEvent(emptyList(), false)))
    }

    @Test
    fun `the cap flags a truncated result`() = runBlocking {
        port.rows["aaaaaaaa-2"] = FakeUserProfilePort.Row("instelce2", ProfileSource.SEED, Instant.EPOCH)
        val result = (FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("inst", limit = 1)) as Either.Right).value
        assertThat(result.userIds.size).isEqualTo(1)
        assertThat(result.truncated).isTrue()
    }
}
