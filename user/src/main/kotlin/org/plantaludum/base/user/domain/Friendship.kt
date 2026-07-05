package org.plantaludum.base.user.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDateTime

internal interface FriendshipFields {
    val id: FriendshipId
    val pair: UserPair
    val requestedBy: UserId
    val createdAt: LocalDateTime
}

internal data class FriendshipData(
    override val id: FriendshipId,
    override val pair: UserPair,
    override val requestedBy: UserId,
    override val createdAt: LocalDateTime,
) : FriendshipFields

internal sealed class Friendship : FriendshipFields {
    abstract val status: FriendshipStatus

    companion object {
        context(raise: Raise<ValidationErrors>)
        fun newFriendshipData(
            id: FriendshipId,
            pair: UserPair,
            requestedBy: UserId,
            createdAt: LocalDateTime,
        ): FriendshipData {
            raise.ensure(pair.contains(requestedBy)) {
                nonEmptyListOf(ValidationError("requestedBy must be one of the two users in the pair"))
            }
            return FriendshipData(id, pair, requestedBy, createdAt)
        }
    }
}

/** A friend request awaiting a response. Carries no [RespondedFriendship.respondedAt]. */
internal data class PendingFriendship(private val data: FriendshipData) : Friendship(), FriendshipFields by data {
    override val status = FriendshipStatus.PENDING

    fun accept(at: LocalDateTime): RespondedFriendship = RespondedFriendship.resolved(data, FriendshipStatus.ACCEPTED, at)

    fun decline(at: LocalDateTime): RespondedFriendship = RespondedFriendship.resolved(data, FriendshipStatus.DECLINED, at)

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: FriendshipId,
            pair: UserPair,
            requestedBy: UserId,
            createdAt: LocalDateTime,
        ) = PendingFriendship(newFriendshipData(id, pair, requestedBy, createdAt))
    }
}

/**
 * A friendship that has been responded to. [status] is always `ACCEPTED` or `DECLINED` (never
 * `PENDING`) and [respondedAt] is always present — the nullable-`respondedAt` of the model is made
 * unrepresentable-otherwise by this type.
 */
internal data class RespondedFriendship private constructor(
    override val status: FriendshipStatus,
    val respondedAt: LocalDateTime,
    private val data: FriendshipData,
) : Friendship(), FriendshipFields by data {

    companion object {
        /** Construct from an already-validated [FriendshipData] and a non-`PENDING` status. */
        internal fun resolved(data: FriendshipData, status: FriendshipStatus, respondedAt: LocalDateTime): RespondedFriendship {
            require(status != FriendshipStatus.PENDING) { "A responded friendship cannot be PENDING" }
            return RespondedFriendship(status, respondedAt, data)
        }

        context(raise: Raise<ValidationErrors>)
        fun of(
            id: FriendshipId,
            pair: UserPair,
            requestedBy: UserId,
            createdAt: LocalDateTime,
            status: FriendshipStatus,
            respondedAt: LocalDateTime,
        ): RespondedFriendship {
            raise.ensure(status != FriendshipStatus.PENDING) {
                nonEmptyListOf(ValidationError("A responded friendship cannot have status PENDING"))
            }
            return RespondedFriendship(status, respondedAt, newFriendshipData(id, pair, requestedBy, createdAt))
        }
    }
}
