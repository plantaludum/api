package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private class RecordingFindQuizPort(private val result: PagedResult<Quiz>) : FindQuizPort {
    var lastCriteria: QuizSearchCriteria? = null
    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(null)
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> {
        lastCriteria = criteria
        return Either.Right(result)
    }
}

// Fake FriendshipApi: only getFriends is exercised; other methods are unused in search.
private class FakeFriendshipApi(private val friends: List<FriendshipDtoOut>) : FriendshipApi {
    var getFriendsCalls = 0
    override suspend fun getFriends(query: GetFriendsQuery) =
        FriendsRetrievedEvent(friends).right()
            .also { getFriendsCalls++ }
    override suspend fun sendFriendRequest(command: SendFriendRequestCommand) = TODO()
    override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) = TODO()
    override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) = TODO()
    override suspend fun removeFriend(command: RemoveFriendCommand) = TODO()
    override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) = TODO()
    override suspend fun areFriends(query: AreFriendsQuery) = TODO()
}

private fun friendship(userA: String, userB: String, status: FriendshipStatusDto) = FriendshipDtoOut(
    id = "f", userA = userA, userB = userB, requestedBy = userA, status = status,
    createdAt = LocalDateTime.now(), respondedAt = null,
)

class SearchQuizzesUseCaseTest {

    private val emptyPage = PagedResult<Quiz>(emptyList(), page = 0, size = 20, totalElements = 0L)

    @Test
    fun `anonymous caller does not resolve friends and passes empty friend set`() {
        runBlocking {
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(emptyList())
            val useCase = SearchQuizzesUseCase(port, friendshipApi)

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, name = "flore"))

            assertThat(result.isRight()).isTrue()
            assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)
            assertThat(port.lastCriteria!!.friendIds).isEqualTo(emptySet())
            assertThat(port.lastCriteria!!.name).isEqualTo("flore")
        }
    }

    @Test
    fun `authenticated caller resolves accepted friends as the other user id`() {
        runBlocking {
            val caller = "caller-1"
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(
                listOf(
                    friendship(userA = caller, userB = "friend-a", status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = "friend-b", userB = caller, status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = caller, userB = "pending-c", status = FriendshipStatusDto.PENDING),
                ),
            )
            val useCase = SearchQuizzesUseCase(port, friendshipApi)

            useCase.execute(SearchQuizzesQuery(callerId = caller))

            assertThat(friendshipApi.getFriendsCalls).isEqualTo(1)
            assertThat(port.lastCriteria!!.friendIds.toList())
                .containsExactlyInAnyOrder("friend-a", "friend-b")
        }
    }
}
