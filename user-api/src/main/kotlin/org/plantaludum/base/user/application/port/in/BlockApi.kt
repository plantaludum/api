package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Commands
data class BlockUserCommand(
    val blockerId: String,
    val blockedId: String,
) : Command

data class UnblockUserCommand(
    val blockerId: String,
    val blockedId: String,
) : Command

// Queries
data class GetBlockedUsersQuery(val blockerId: String) : Query

// Events
sealed interface BlockEvent

data class UserBlockedEvent(val block: BlockDtoOut) : AppEvent(), BlockEvent

data class UserUnblockedEvent(val blockerId: String, val blockedId: String) : AppEvent(), BlockEvent

data class BlockedUsersRetrievedEvent(val blocks: List<BlockDtoOut>) : AppEvent(), BlockEvent

// Errors
sealed interface BlockError : ApplicationError

data class AlreadyBlockedError(override val message: String) : BlockError, ConflictApplicationError {
    override val code = "ALREADY_BLOCKED"
    override val metadata: Map<String, String> = emptyMap()
}

data class BlockNotFoundError(override val message: String) : BlockError, NotFoundApplicationError {
    override val code = "BLOCK_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

interface BlockApi {
    suspend fun blockUser(command: BlockUserCommand): Either<ApplicationError, UserBlockedEvent>
    suspend fun unblockUser(command: UnblockUserCommand): Either<ApplicationError, UserUnblockedEvent>
    suspend fun getBlockedUsers(query: GetBlockedUsersQuery): Either<ApplicationError, BlockedUsersRetrievedEvent>
}
