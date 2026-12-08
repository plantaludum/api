package org.plantaludum.base.user.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.hasSize
import org.valiktor.functions.isNotBlank
import org.valiktor.validate

/**
 * A Keycloak username (`preferred_username`): the value searched by name and shown on quiz cards.
 * Kept verbatim, without trimming or case folding, because the search folds case and accents in
 * SQL and the display must show what Keycloak holds.
 */
class Username private constructor(override val value: String) : SimpleType<String>() {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): Username = ensure {
            validate(Username(value)) {
                validate(Username::value).isNotBlank().hasSize(max = 255)
            }
        }.bind()
    }

    override fun equals(other: Any?): Boolean = other is Username && other.value == value
    override fun hashCode(): Int = value.hashCode()
}

/** One row of the local mirror of Keycloak identities: the subject and its current username. */
internal data class UserProfile(val id: UserId, val username: Username)

/**
 * Who wrote the mirrored value. [SEED] rows are demo data (dev seeders): never deleted by the
 * Keycloak reconciliation and always overwritable (their freshness is the epoch).
 */
internal enum class ProfileSource { JWT, KEYCLOAK, SEED }
