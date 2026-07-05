package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.domain.Friendship
import org.plantaludum.common.workflow.WorkflowError

internal interface FindFriendshipPort {
    suspend fun findById(id: String): Either<WorkflowError, Friendship?>
    suspend fun findByPair(lowerUserId: String, upperUserId: String): Either<WorkflowError, Friendship?>
    suspend fun findAcceptedForUser(userId: String): Either<WorkflowError, List<Friendship>>
    suspend fun findPendingForUser(userId: String): Either<WorkflowError, List<Friendship>>
}
