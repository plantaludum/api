package org.plantaludum.base.user.domain

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/** A friendship identifier. */
internal class FriendshipId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): FriendshipId = uuidId(value, ::FriendshipId)

        fun generate(): FriendshipId = FriendshipId(newUuid())
    }
}
