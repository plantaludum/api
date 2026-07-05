package org.plantaludum.base.user.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDateTime

/**
 * A directional block: [blocker] no longer wants to interact with [blocked]. Independent of
 * friendship (see the User context model) — blocking neither requires nor breaks an existing
 * friendship. A user cannot block themselves.
 */
internal data class Block private constructor(
    val id: BlockId,
    val blocker: UserId,
    val blocked: UserId,
    val createdAt: LocalDateTime,
) {
    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(id: BlockId, blocker: UserId, blocked: UserId, createdAt: LocalDateTime): Block {
            raise.ensure(blocker.value != blocked.value) {
                nonEmptyListOf(ValidationError("A user cannot block themselves"))
            }
            return Block(id, blocker, blocked, createdAt)
        }
    }
}
