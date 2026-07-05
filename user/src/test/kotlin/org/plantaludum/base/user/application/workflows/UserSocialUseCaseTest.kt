package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.AlreadyBlockedError
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.BlockEvent
import org.plantaludum.base.user.application.port.`in`.BlockNotFoundError
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendRequestNotPendingError
import org.plantaludum.base.user.application.port.`in`.FriendshipAccessDeniedError
import org.plantaludum.base.user.application.port.`in`.FriendshipAlreadyExistsError
import org.plantaludum.base.user.application.port.`in`.FriendshipEvent
import org.plantaludum.base.user.application.port.`in`.FriendshipNotAcceptedError
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.base.user.application.port.out.BlockEventPort
import org.plantaludum.base.user.application.port.out.FindBlockPort
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.Block
import org.plantaludum.base.user.domain.BlockId
import org.plantaludum.base.user.domain.Friendship
import org.plantaludum.base.user.domain.FriendshipId
import org.plantaludum.base.user.domain.PendingFriendship
import org.plantaludum.base.user.domain.RespondedFriendship
import org.plantaludum.base.user.domain.UserPair
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private const val A = "aaaaaaaa"
private const val B = "bbbbbbbb"
private val NOW: LocalDateTime = LocalDateTime.now()

private fun pending(id: FriendshipId = FriendshipId.generate(), requester: String = A): PendingFriendship =
    either<ValidationErrors, PendingFriendship> {
        PendingFriendship.of(id, UserPair.of(UserId.of(A), UserId.of(B)), UserId.of(requester), NOW)
    }.getOrNull()!!

private fun accepted(): RespondedFriendship = pending().accept(NOW)

private fun declined(id: FriendshipId): RespondedFriendship = pending(id).decline(NOW)

private fun block(): Block =
    either<ValidationErrors, Block> { Block.of(BlockId.generate(), UserId.of(A), UserId.of(B), NOW) }.getOrNull()!!

private class FakeFindFriendshipPort(
    val byId: Friendship? = null,
    val byPair: Friendship? = null,
    val accepted: List<Friendship> = emptyList(),
    val pending: List<Friendship> = emptyList(),
) : FindFriendshipPort {
    override suspend fun findById(id: String): Either<WorkflowError, Friendship?> = Either.Right(byId)
    override suspend fun findByPair(lowerUserId: String, upperUserId: String): Either<WorkflowError, Friendship?> = Either.Right(byPair)
    override suspend fun findAcceptedForUser(userId: String): Either<WorkflowError, List<Friendship>> = Either.Right(accepted)
    override suspend fun findPendingForUser(userId: String): Either<WorkflowError, List<Friendship>> = Either.Right(pending)
}

private class FakeFriendshipEventPort : FriendshipEventPort {
    override suspend fun <T : FriendshipEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

private class FakeFindBlockPort(
    val byPair: Block? = null,
    val byBlocker: List<Block> = emptyList(),
) : FindBlockPort {
    override suspend fun findByBlockerAndBlocked(blockerId: String, blockedId: String): Either<WorkflowError, Block?> = Either.Right(byPair)
    override suspend fun findByBlocker(blockerId: String): Either<WorkflowError, List<Block>> = Either.Right(byBlocker)
}

private class FakeBlockEventPort : BlockEventPort {
    override suspend fun <T : BlockEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

class SendFriendRequestUseCaseTest {

    private fun useCase(existing: Friendship? = null) =
        SendFriendRequestUseCase(FakeFindFriendshipPort(byPair = existing), FakeFriendshipEventPort())

    @Test
    fun `sends a pending request for a fresh pair`() {
        runBlocking {
            val result = useCase().execute(SendFriendRequestCommand(A, B))
            assertThat(result.isRight()).isTrue()
            val event = (result as Either.Right).value
            assertThat(event.friendship.status).isEqualTo(FriendshipStatusDto.PENDING)
            assertThat(event.friendship.requestedBy).isEqualTo(A)
        }
    }

    @Test
    fun `rejects a self request`() {
        runBlocking {
            val result = useCase().execute(SendFriendRequestCommand(A, A))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(ApplicationError.Validation::class)
        }
    }

    @Test
    fun `rejects a request when one already exists`() {
        runBlocking {
            val result = useCase(existing = pending()).execute(SendFriendRequestCommand(A, B))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(FriendshipAlreadyExistsError::class)
        }
    }

    @Test
    fun `re-opens a declined friendship reusing its id`() {
        runBlocking {
            val declinedId = FriendshipId.generate()
            val result = useCase(existing = declined(declinedId)).execute(SendFriendRequestCommand(B, A))
            assertThat(result.isRight()).isTrue()
            val event = (result as Either.Right).value
            assertThat(event.friendship.status).isEqualTo(FriendshipStatusDto.PENDING)
            assertThat(event.friendship.id).isEqualTo(declinedId.value)
            assertThat(event.friendship.requestedBy).isEqualTo(B)
        }
    }
}

class RespondToFriendRequestUseCaseTest {

    private fun useCase(existing: Friendship?) =
        RespondToFriendRequestUseCase(FakeFindFriendshipPort(byId = existing), FakeFriendshipEventPort())

    @Test
    fun `recipient can accept a pending request`() {
        runBlocking {
            val p = pending(requester = A)
            val result = useCase(p).execute(RespondToFriendRequestCommand(responderId = B, friendshipId = p.id.value, accept = true))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.friendship.status).isEqualTo(FriendshipStatusDto.ACCEPTED)
        }
    }

    @Test
    fun `requester cannot respond to their own request`() {
        runBlocking {
            val p = pending(requester = A)
            val result = useCase(p).execute(RespondToFriendRequestCommand(responderId = A, friendshipId = p.id.value, accept = true))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(FriendshipAccessDeniedError::class)
        }
    }

    @Test
    fun `cannot respond to an already-responded request`() {
        runBlocking {
            val a = accepted()
            val result = useCase(a).execute(RespondToFriendRequestCommand(responderId = B, friendshipId = a.id.value, accept = false))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(FriendRequestNotPendingError::class)
        }
    }

    @Test
    fun `not found when the request is missing`() {
        runBlocking {
            val result = useCase(null).execute(RespondToFriendRequestCommand(responderId = B, friendshipId = FriendshipId.generate().value, accept = true))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(ApplicationError::class)
        }
    }
}

class CancelAndRemoveFriendUseCaseTest {

    @Test
    fun `requester can cancel their pending request`() {
        runBlocking {
            val p = pending(requester = A)
            val useCase = CancelFriendRequestUseCase(FakeFindFriendshipPort(byId = p), FakeFriendshipEventPort())
            val result = useCase.execute(CancelFriendRequestCommand(requesterId = A, friendshipId = p.id.value))
            assertThat(result.isRight()).isTrue()
        }
    }

    @Test
    fun `non-requester cannot cancel`() {
        runBlocking {
            val p = pending(requester = A)
            val useCase = CancelFriendRequestUseCase(FakeFindFriendshipPort(byId = p), FakeFriendshipEventPort())
            val result = useCase.execute(CancelFriendRequestCommand(requesterId = B, friendshipId = p.id.value))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(FriendshipAccessDeniedError::class)
        }
    }

    @Test
    fun `a participant can remove an accepted friendship`() {
        runBlocking {
            val a = accepted()
            val useCase = RemoveFriendUseCase(FakeFindFriendshipPort(byId = a), FakeFriendshipEventPort())
            val result = useCase.execute(RemoveFriendCommand(userId = B, friendshipId = a.id.value))
            assertThat(result.isRight()).isTrue()
        }
    }

    @Test
    fun `cannot remove a friendship that is not accepted`() {
        runBlocking {
            val p = pending()
            val useCase = RemoveFriendUseCase(FakeFindFriendshipPort(byId = p), FakeFriendshipEventPort())
            val result = useCase.execute(RemoveFriendCommand(userId = A, friendshipId = p.id.value))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(FriendshipNotAcceptedError::class)
        }
    }
}

class AreFriendsUseCaseTest {

    @Test
    fun `true when an accepted friendship exists`() {
        runBlocking {
            val result = AreFriendsUseCase(FakeFindFriendshipPort(byPair = accepted())).execute(AreFriendsQuery(A, B))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.areFriends).isTrue()
        }
    }

    @Test
    fun `false when no friendship exists`() {
        runBlocking {
            val result = AreFriendsUseCase(FakeFindFriendshipPort(byPair = null)).execute(AreFriendsQuery(A, B))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.areFriends).isEqualTo(false)
        }
    }

    @Test
    fun `false for the same user without erroring`() {
        runBlocking {
            val result = AreFriendsUseCase(FakeFindFriendshipPort()).execute(AreFriendsQuery(A, A))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.areFriends).isEqualTo(false)
        }
    }
}

class BlockUseCaseTest {

    @Test
    fun `blocks a user`() {
        runBlocking {
            val useCase = BlockUserUseCase(FakeFindBlockPort(byPair = null), FakeBlockEventPort())
            val result = useCase.execute(BlockUserCommand(A, B))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.block.blocker).isEqualTo(A)
        }
    }

    @Test
    fun `rejects blocking yourself`() {
        runBlocking {
            val useCase = BlockUserUseCase(FakeFindBlockPort(), FakeBlockEventPort())
            val result = useCase.execute(BlockUserCommand(A, A))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(ApplicationError.Validation::class)
        }
    }

    @Test
    fun `rejects blocking an already-blocked user`() {
        runBlocking {
            val useCase = BlockUserUseCase(FakeFindBlockPort(byPair = block()), FakeBlockEventPort())
            val result = useCase.execute(BlockUserCommand(A, B))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(AlreadyBlockedError::class)
        }
    }

    @Test
    fun `unblocking a non-blocked user is not found`() {
        runBlocking {
            val useCase = UnblockUserUseCase(FakeFindBlockPort(byPair = null), FakeBlockEventPort())
            val result = useCase.execute(UnblockUserCommand(A, B))
            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isInstanceOf(BlockNotFoundError::class)
        }
    }

    @Test
    fun `unblocks an existing block`() {
        runBlocking {
            val useCase = UnblockUserUseCase(FakeFindBlockPort(byPair = block()), FakeBlockEventPort())
            val result = useCase.execute(UnblockUserCommand(A, B))
            assertThat(result.isRight()).isTrue()
        }
    }
}
