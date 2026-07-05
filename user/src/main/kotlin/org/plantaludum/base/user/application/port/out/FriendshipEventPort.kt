package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.FriendshipEvent
import org.plantaludum.common.workflow.WorkflowError

interface FriendshipEventPort {
    suspend fun <T : FriendshipEvent> handle(event: T): Either<WorkflowError, T>
}
