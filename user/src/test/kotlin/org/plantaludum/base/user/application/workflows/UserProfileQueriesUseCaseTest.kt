package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUserAvatarQuery
import org.plantaludum.base.user.application.port.`in`.GetUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.OwnUserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserAvatarGenerationFailedError
import org.plantaludum.base.user.application.port.`in`.UserAvatarImage
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UserProfileNotFoundError
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.common.workflow.ServerError
import java.time.Instant

class UserProfileQueriesUseCaseTest {

    private val port = FakeUserProfilePort().apply {
        rows["aaaaaaaa-1"] = FakeUserProfilePort.Row("instelce", ProfileSource.SEED, Instant.EPOCH)
    }
    private val avatars = FakeUserAvatarPort()
    private val generator = FakeAvatarGenerator()
    private val address = AvatarAddress { userId, revision -> "/avatars/$userId?v=$revision" }
    private val ownProfile = GetOwnUserProfileUseCase(port, EnsureUserAvatar(avatars, generator), address)
    private val publicProfile = GetUserProfileUseCase(port, EnsureUserAvatar(avatars, generator), address)
    private val avatarImage = GetUserAvatarUseCase(port, EnsureUserAvatar(avatars, generator))

    @Test
    fun `an empty id set returns an empty map without reading the mirror`(): Unit = runBlocking {
        port.failWith = ServerError("must not be called")
        val result = GetUsernamesUseCase(port).execute(GetUsernamesQuery(emptySet()))
        assertThat((result as Either.Right).value.usernames).isEqualTo(emptyMap())
    }

    @Test
    fun `unknown ids are simply absent`(): Unit = runBlocking {
        val result = GetUsernamesUseCase(port).execute(GetUsernamesQuery(setOf("aaaaaaaa-1", "unknown-1")))
        assertThat((result as Either.Right).value.usernames).isEqualTo(mapOf("aaaaaaaa-1" to "instelce"))
    }

    @Test
    fun `a failing mirror is a typed application error`(): Unit = runBlocking {
        port.failWith = ServerError("db down")
        val result = FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("inst"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `the own profile is a member since the registration date when it is known`(): Unit = runBlocking {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        port.rows["aaaaaaaa-3"] = FakeUserProfilePort.Row(
            "instelce", ProfileSource.KEYCLOAK, Instant.parse("2026-06-02T08:00:00Z"), registeredAt = registeredAt,
        )
        val result = ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-3", "token-name"))
        assertThat((result as Either.Right).value)
            .isEqualTo(OwnUserProfileDtoOut("aaaaaaaa-3", "instelce", registeredAt, "/avatars/aaaaaaaa-3?v=1"))
    }

    @Test
    fun `the own profile is a member since the first record when the registration date is unknown`(): Unit = runBlocking {
        val firstRecordedAt = Instant.parse("2026-06-02T08:00:00Z")
        port.rows["aaaaaaaa-3"] = FakeUserProfilePort.Row("instelce", ProfileSource.JWT, firstRecordedAt)
        val result = ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-3", "instelce"))
        assertThat((result as Either.Right).value.memberSince).isEqualTo(firstRecordedAt)
    }

    @Test
    fun `the own profile without a row carries the username of the token and no date`(): Unit = runBlocking {
        val result = ownProfile.execute(GetOwnUserProfileQuery("unknown-1", "token-name"))
        assertThat((result as Either.Right).value).isEqualTo(OwnUserProfileDtoOut("unknown-1", "token-name", null))
    }

    @Test
    fun `an own profile that cannot be read is a typed application error`(): Unit = runBlocking {
        port.failWith = ServerError("db down")
        val result = ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-1", "instelce"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `the public profile of a known user carries the registration date`(): Unit = runBlocking {
        val registeredAt = Instant.parse("2024-03-14T09:30:00Z")
        port.rows["aaaaaaaa-4"] = FakeUserProfilePort.Row(
            "flora_montana", ProfileSource.KEYCLOAK, Instant.parse("2026-06-02T08:00:00Z"), registeredAt = registeredAt,
        )
        val result = publicProfile.execute(GetUserProfileQuery("aaaaaaaa-4"))
        assertThat((result as Either.Right).value)
            .isEqualTo(UserProfileDtoOut("aaaaaaaa-4", "flora_montana", registeredAt, "/avatars/aaaaaaaa-4?v=1"))
    }

    @Test
    fun `the public profile of a seeded user is a member since the time it was written`(): Unit = runBlocking {
        val result = publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1"))
        assertThat((result as Either.Right).value)
            .isEqualTo(UserProfileDtoOut("aaaaaaaa-1", "instelce", Instant.EPOCH, "/avatars/aaaaaaaa-1?v=1"))
    }

    @Test
    fun `the public profile of an unknown id is not found`(): Unit = runBlocking {
        val result = publicProfile.execute(GetUserProfileQuery("unknown-1"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileNotFoundError::class)
    }

    @Test
    fun `an id that is not a valid account id is not found without reading the mirror`(): Unit = runBlocking {
        port.failWith = ServerError("must not be called")
        val result = publicProfile.execute(GetUserProfileQuery("a b"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileNotFoundError::class)
    }

    @Test
    fun `a public profile that cannot be read is a typed application error`(): Unit = runBlocking {
        port.failWith = ServerError("db down")
        val result = publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1"))
        assertThat((result as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `the own profile and the public profile of an account carry the same avatar address`(): Unit = runBlocking {
        val own = (ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-1", "instelce")) as Either.Right).value
        val public = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(own.avatarUrl).isEqualTo("/avatars/aaaaaaaa-1?v=1")
        assertThat(public.avatarUrl).isEqualTo(own.avatarUrl)
        assertThat(generator.seeds).isEqualTo(listOf("aaaaaaaa-1"))
    }

    @Test
    fun `the avatar address is the same at each read`(): Unit = runBlocking {
        val first = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value
        val second = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(second.avatarUrl).isEqualTo(first.avatarUrl)
    }

    @Test
    fun `a profile whose avatar cannot be generated is answered without an address`(): Unit = runBlocking {
        generator.failWith = ServerError("generator down")

        val own = (ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-1", "token-name")) as Either.Right).value
        val public = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(own).isEqualTo(OwnUserProfileDtoOut("aaaaaaaa-1", "instelce", Instant.EPOCH, null))
        assertThat(public).isEqualTo(UserProfileDtoOut("aaaaaaaa-1", "instelce", Instant.EPOCH, null))
    }

    @Test
    fun `a profile whose avatar cannot be read or stored is answered without an address`(): Unit = runBlocking {
        avatars.failReadsWith = ServerError("db down")
        val unread = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value
        avatars.failReadsWith = null
        avatars.failInsertWith = ServerError("db down")
        val unstored = (ownProfile.execute(GetOwnUserProfileQuery("aaaaaaaa-1", "instelce")) as Either.Right).value

        assertThat(unread.avatarUrl).isNull()
        assertThat(unstored.avatarUrl).isNull()
    }

    @Test
    fun `with generation switched off a profile without an avatar has no address`(): Unit = runBlocking {
        val off = GetUserProfileUseCase(port, EnsureUserAvatar(avatars, generator = null), address)

        val profile = (off.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(profile.avatarUrl).isNull()
    }

    @Test
    fun `an own profile without a row generates no avatar`(): Unit = runBlocking {
        val result = ownProfile.execute(GetOwnUserProfileQuery("unknown-1", "token-name"))

        assertThat((result as Either.Right).value.avatarUrl).isNull()
        assertThat(generator.seeds).isEmpty()
    }

    @Test
    fun `the avatar image of an account is generated at the first read and kept`(): Unit = runBlocking {
        val first = (avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1")) as Either.Right).value
        val second = (avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(first).isEqualTo(UserAvatarImage(FakeAvatarGenerator.svgOf("aaaaaaaa-1"), revision = 1))
        assertThat(second).isEqualTo(first)
        assertThat(generator.seeds).isEqualTo(listOf("aaaaaaaa-1"))
    }

    @Test
    fun `the profile read after the avatar carries the address of that image`(): Unit = runBlocking {
        val image = (avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1")) as Either.Right).value

        val profile = (publicProfile.execute(GetUserProfileQuery("aaaaaaaa-1")) as Either.Right).value

        assertThat(profile.avatarUrl).isEqualTo("/avatars/aaaaaaaa-1?v=${image.revision}")
        assertThat(generator.seeds).isEqualTo(listOf("aaaaaaaa-1"))
    }

    @Test
    fun `the avatar of an unknown id is not found and nothing is generated`(): Unit = runBlocking {
        val result = avatarImage.execute(GetUserAvatarQuery("unknown-1"))

        assertThat((result as Either.Left).value).isInstanceOf(UserProfileNotFoundError::class)
        assertThat(generator.seeds).isEmpty()
    }

    @Test
    fun `the avatar of an id that is not a valid account id is not found without reading the mirror`(): Unit = runBlocking {
        port.failWith = ServerError("must not be called")

        val result = avatarImage.execute(GetUserAvatarQuery("a b"))

        assertThat((result as Either.Left).value).isInstanceOf(UserProfileNotFoundError::class)
        assertThat(generator.seeds).isEmpty()
    }

    @Test
    fun `an avatar that cannot be generated is a typed application error`(): Unit = runBlocking {
        generator.failWith = ServerError("generator down")

        val result = avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1"))

        assertThat((result as Either.Left).value).isInstanceOf(UserAvatarGenerationFailedError::class)
        assertThat((result.value).code).isEqualTo("USER_AVATAR_GENERATION_FAILED")
    }

    @Test
    fun `with generation switched off an account without an avatar has no image`(): Unit = runBlocking {
        val off = GetUserAvatarUseCase(port, EnsureUserAvatar(avatars, generator = null))

        val result = off.execute(GetUserAvatarQuery("aaaaaaaa-1"))

        assertThat((result as Either.Left).value).isInstanceOf(UserAvatarGenerationFailedError::class)
    }

    @Test
    fun `with generation switched off a kept avatar is still served`(): Unit = runBlocking {
        avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1"))
        val off = GetUserAvatarUseCase(port, EnsureUserAvatar(avatars, generator = null))

        val result = off.execute(GetUserAvatarQuery("aaaaaaaa-1"))

        assertThat((result as Either.Right).value.svg).isEqualTo(FakeAvatarGenerator.svgOf("aaaaaaaa-1"))
    }

    @Test
    fun `an avatar whose profile or store cannot be read is a lookup failure`(): Unit = runBlocking {
        avatars.failReadsWith = ServerError("db down")
        val unreadAvatar = avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1"))
        port.failWith = ServerError("db down")
        val unreadProfile = avatarImage.execute(GetUserAvatarQuery("aaaaaaaa-1"))

        assertThat((unreadAvatar as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
        assertThat((unreadProfile as Either.Left).value).isInstanceOf(UserProfileLookupFailedError::class)
    }

    @Test
    fun `a blank term matches nobody`(): Unit = runBlocking {
        val result = FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("  "))
        assertThat(result).isEqualTo(Either.Right(UserIdsFoundEvent(emptyList(), false)))
    }

    @Test
    fun `the cap flags a truncated result`(): Unit = runBlocking {
        port.rows["aaaaaaaa-2"] = FakeUserProfilePort.Row("instelce2", ProfileSource.SEED, Instant.EPOCH)
        val result = (FindUserIdsByNameUseCase(port).execute(FindUserIdsByNameQuery("inst", limit = 1)) as Either.Right).value
        assertThat(result.userIds.size).isEqualTo(1)
        assertThat(result.truncated).isTrue()
    }
}
