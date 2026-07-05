package org.plantaludum.base.user.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDateTime

private const val A = "aaaaaaaa"
private const val B = "bbbbbbbb"

class UserPairTest {

    @Test
    fun `orders the two users canonically regardless of argument order`() {
        val fromAB = either<ValidationErrors, UserPair> { UserPair.of(UserId.of(A), UserId.of(B)) }.getOrNull()
        val fromBA = either<ValidationErrors, UserPair> { UserPair.of(UserId.of(B), UserId.of(A)) }.getOrNull()

        assertThat(fromAB).isNotNull()
        assertThat(fromAB!!.lower.value).isEqualTo(A)
        assertThat(fromAB.upper.value).isEqualTo(B)
        assertThat(fromBA!!.lower.value).isEqualTo(A)
        assertThat(fromBA.upper.value).isEqualTo(B)
    }

    @Test
    fun `rejects a pair of the same user`() {
        val result = either<ValidationErrors, UserPair> { UserPair.of(UserId.of(A), UserId.of(A)) }
        assertThat(result.isLeft()).isTrue()
    }

    @Test
    fun `contains reports pair membership`() {
        val pair = either<ValidationErrors, UserPair> { UserPair.of(UserId.of(A), UserId.of(B)) }.getOrNull()!!
        assertThat(pair.contains(idOf(A))).isTrue()
        assertThat(pair.contains(idOf("cccccccc"))).isFalse()
    }

    private fun idOf(v: String): UserId = either<ValidationErrors, UserId> { UserId.of(v) }.getOrNull()!!
}

class FriendshipTest {

    private val now: LocalDateTime = LocalDateTime.now()

    private fun pending(): PendingFriendship = either<ValidationErrors, PendingFriendship> {
        PendingFriendship.of(FriendshipId.generate(), UserPair.of(UserId.of(A), UserId.of(B)), UserId.of(A), now)
    }.getOrNull()!!

    @Test
    fun `accepting a pending request yields an ACCEPTED responded friendship with a respondedAt`() {
        val accepted = pending().accept(now)
        assertThat(accepted.status).isEqualTo(FriendshipStatus.ACCEPTED)
        assertThat(accepted.respondedAt).isEqualTo(now)
    }

    @Test
    fun `declining a pending request yields a DECLINED responded friendship`() {
        val declined = pending().decline(now)
        assertThat(declined.status).isEqualTo(FriendshipStatus.DECLINED)
        assertThat(declined.respondedAt).isEqualTo(now)
    }

    @Test
    fun `requestedBy must be a member of the pair`() {
        val result = either<ValidationErrors, PendingFriendship> {
            PendingFriendship.of(FriendshipId.generate(), UserPair.of(UserId.of(A), UserId.of(B)), UserId.of("cccccccc"), now)
        }
        assertThat(result.isLeft()).isTrue()
    }
}
