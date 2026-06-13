package org.plantaludum.base.user.domain

import arrow.core.raise.Raise
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.EmailAddress
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toEmailAddress
import org.plantaludum.common.types.toNonEmptyString

internal interface UserFields {
    val id: UserId
    val email: EmailAddress
    val emailVerified: Boolean
    val username: NonEmptyString
    val givenName: NonEmptyString
    val lastName: NonEmptyString
}

internal data class UserData(
    override val id: UserId,
    override val email: EmailAddress,
    override val emailVerified: Boolean,
    override val username: NonEmptyString,
    override val givenName: NonEmptyString,
    override val lastName: NonEmptyString
): UserFields

internal sealed class User: UserFields {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun newUserData(
            id: String,
            email: String,
            emailVerified: Boolean,
            username: String,
            givenName: String,
            lastName: String
        ) = UserData(
            UserId.of(id),
            email.toEmailAddress(),
            emailVerified,
            username.toNonEmptyString(),
            givenName.toNonEmptyString(),
            lastName.toNonEmptyString()
        )
    }

}

internal data class ActiveUser(
    private val data: UserData
): User(), UserFields by data {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: String,
            email: String,
            emailVerified: Boolean,
            username: String,
            givenName: String,
            lastName: String
        ) = ActiveUser(
            newUserData(
                id,
                email,
                emailVerified,
                username,
                givenName,
                lastName
            )
        )
    }
}
