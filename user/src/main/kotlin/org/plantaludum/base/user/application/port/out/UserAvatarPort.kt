package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.common.workflow.WorkflowError

internal interface UserAvatarPort {

    /** The revision of the avatar of [userId], without loading the image; `null` when it has none. */
    suspend fun findRevision(userId: String): Either<WorkflowError, Int?>

    /** The avatar of [userId] with its image; `null` when it has none. */
    suspend fun find(userId: String): Either<WorkflowError, UserAvatar?>

    /**
     * Keeps [avatar] unless the account already has one: the avatar already kept is never
     * replaced. The account must have a profile.
     */
    suspend fun insertIfAbsent(avatar: GeneratedUserAvatar): Either<WorkflowError, Unit>
}
