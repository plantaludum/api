package org.plantaludum.base.user.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.persistence.UuidGenerator
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.isValid
import org.valiktor.validate
import java.util.UUID

/** A block identifier */
internal class BlockId private constructor(override val value: String) : SimpleType<String>() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): BlockId = ensure {
            validate(BlockId(value)) {
                validate(BlockId::value).isValid { runCatching { UUID.fromString(it) }.isSuccess }
            }
        }.bind()

        fun generate(): BlockId = BlockId(UuidGenerator.nextId())
    }
}
