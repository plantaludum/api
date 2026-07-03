package org.plantaludum.base.user

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.matches
import org.valiktor.validate

/**
 * A Keycloak subject id (`sub` claim) or any other identifier following the same shape:
 * 8-255 characters of letters, digits, `-`, `.`, `_`, or `|`.
 */
class UserId private constructor(override val value: String): SimpleType<String>() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): UserId = ensure {
            validate(UserId(value)) {
                validate(UserId::value).matches("^[A-Za-z0-9\\-._|]{8,255}$".toRegex())
            }
        }.bind()
    }

}
