package org.plantaludum.base.user.application.workflows

import org.plantaludum.base.user.application.port.`in`.AlreadyBlockedError
import org.plantaludum.base.user.application.port.`in`.BlockNotFoundError
import org.plantaludum.base.user.application.port.`in`.FriendRequestNotPendingError
import org.plantaludum.base.user.application.port.`in`.FriendshipAccessDeniedError
import org.plantaludum.base.user.application.port.`in`.FriendshipAlreadyExistsError
import org.plantaludum.base.user.application.port.`in`.FriendshipNotAcceptedError
import org.plantaludum.base.user.application.port.`in`.FriendshipNotFoundError
import org.plantaludum.common.application.error.ApplicationError
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

internal const val FRIENDSHIP_NOT_FOUND_CODE = "FRIENDSHIP_NOT_FOUND"
internal const val FRIENDSHIP_ALREADY_EXISTS_CODE = "FRIENDSHIP_ALREADY_EXISTS"
internal const val FRIENDSHIP_ACCESS_DENIED_CODE = "FRIENDSHIP_ACCESS_DENIED"
internal const val FRIEND_REQUEST_NOT_PENDING_CODE = "FRIEND_REQUEST_NOT_PENDING"
internal const val FRIENDSHIP_NOT_ACCEPTED_CODE = "FRIENDSHIP_NOT_ACCEPTED"
internal const val ALREADY_BLOCKED_CODE = "ALREADY_BLOCKED"
internal const val BLOCK_NOT_FOUND_CODE = "BLOCK_NOT_FOUND"

internal fun mapUserSocialDomainError(domainError: UseCaseError.DomainError): ApplicationError? =
    when (domainError.code) {
        FRIENDSHIP_NOT_FOUND_CODE -> FriendshipNotFoundError(domainError.message)
        FRIENDSHIP_ALREADY_EXISTS_CODE -> FriendshipAlreadyExistsError(domainError.message)
        FRIENDSHIP_ACCESS_DENIED_CODE -> FriendshipAccessDeniedError(domainError.message)
        FRIEND_REQUEST_NOT_PENDING_CODE -> FriendRequestNotPendingError(domainError.message)
        FRIENDSHIP_NOT_ACCEPTED_CODE -> FriendshipNotAcceptedError(domainError.message)
        ALREADY_BLOCKED_CODE -> AlreadyBlockedError(domainError.message)
        BLOCK_NOT_FOUND_CODE -> BlockNotFoundError(domainError.message)
        else -> null
    }
