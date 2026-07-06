package org.plantaludum.base.user.domain

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/** A block identifier. */
internal class BlockId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): BlockId = uuidId(value, ::BlockId)

        fun generate(): BlockId = BlockId(newUuid())
    }
}
