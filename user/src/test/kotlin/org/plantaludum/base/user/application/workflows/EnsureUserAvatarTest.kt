package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.out.AvatarGenerationError
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.common.workflow.ServerError

class EnsureUserAvatarTest {

    private val userId = "00000000-0000-0000-0000-000000000001"
    private val store = FakeUserAvatarPort()
    private val generator = FakeAvatarGenerator(styleVersion = "0.2.0")
    private val ensure = EnsureUserAvatar(store, generator)

    private fun keep(svg: String) {
        store.kept[userId] = GeneratedUserAvatar(userId, seed = userId, styleVersion = "0.1.0", svg = svg)
    }

    @Test
    fun `an account with an avatar keeps it and nothing is generated`(): Unit = runBlocking {
        keep("<svg>kept</svg>")

        assertThat(ensure.revision(userId)).isEqualTo(Either.Right(1))
        assertThat(ensure.avatar(userId)).isEqualTo(Either.Right(UserAvatar(userId, "<svg>kept</svg>", 1)))
        assertThat(generator.seeds).isEmpty()
        assertThat(store.kept.getValue(userId).styleVersion).isEqualTo("0.1.0")
    }

    @Test
    fun `the first read generates with the account id as seed and keeps the style version`(): Unit = runBlocking {
        assertThat(ensure.revision(userId)).isEqualTo(Either.Right(1))

        assertThat(generator.seeds).containsExactly(userId)
        assertThat(store.kept.getValue(userId))
            .isEqualTo(GeneratedUserAvatar(userId, seed = userId, styleVersion = "0.2.0", svg = FakeAvatarGenerator.svgOf(userId)))

        assertThat(ensure.avatar(userId)).isEqualTo(Either.Right(UserAvatar(userId, FakeAvatarGenerator.svgOf(userId), 1)))
        assertThat(generator.seeds).containsExactly(userId)
    }

    @Test
    fun `a read that loses the insert race gives the avatar stored by the winner`(): Unit = runBlocking {
        store.beforeInsert = { keep("<svg>winner</svg>") }

        assertThat(ensure.avatar(userId)).isEqualTo(Either.Right(UserAvatar(userId, "<svg>winner</svg>", 1)))
    }

    @Test
    fun `a generator failure gives no avatar and stores nothing`(): Unit = runBlocking {
        generator.failWith = AvatarGenerationError.TimedOut()

        val result = ensure.revision(userId)

        assertThat((result as Either.Left).value).isInstanceOf(AvatarUnavailable.GenerationFailed::class)
        assertThat(store.kept).isEmpty()
    }

    @Test
    fun `a store that cannot be read gives no avatar and generates nothing`(): Unit = runBlocking {
        store.failReadsWith = ServerError("down")

        val result = ensure.revision(userId)

        assertThat((result as Either.Left).value).isInstanceOf(AvatarUnavailable.ReadFailed::class)
        assertThat(generator.seeds).isEmpty()
    }

    @Test
    fun `an insert that fails gives no avatar`(): Unit = runBlocking {
        store.failInsertWith = ServerError("down")

        assertThat((ensure.avatar(userId) as Either.Left).value).isInstanceOf(AvatarUnavailable.NotKept::class)
    }

    @Test
    fun `an avatar that is not stored after its insert gives no avatar`(): Unit = runBlocking {
        store.keepsInserts = false

        assertThat((ensure.avatar(userId) as Either.Left).value).isInstanceOf(AvatarUnavailable.NotKept::class)
    }

    @Test
    fun `with generation switched off an account without an avatar gets none`(): Unit = runBlocking {
        val off = EnsureUserAvatar(store, generator = null)

        assertThat(off.revision(userId)).isEqualTo(Either.Left(AvatarUnavailable.GenerationOff))
        assertThat(store.kept).isEmpty()
    }

    @Test
    fun `with generation switched off a kept avatar is still given`(): Unit = runBlocking {
        keep("<svg>kept</svg>")
        val off = EnsureUserAvatar(store, generator = null)

        assertThat(off.avatar(userId)).isEqualTo(Either.Right(UserAvatar(userId, "<svg>kept</svg>", 1)))
    }
}
