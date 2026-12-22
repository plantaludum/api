package org.plantaludum.base.user.adapter.`in`.keycloak

import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.JwtAuthenticationConverter
import org.plantaludum.base.user.application.port.`in`.RecordSeenUser
import org.plantaludum.base.user.application.port.`in`.Role
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.springframework.beans.factory.ObjectProvider
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Translates a verified Keycloak JWT into the caller's [AuthenticatedUser]. Runs on every request
 * that carries a token, `permitAll` routes (search, feed) included.
 *
 * Once the user is built, the caller's `(sub, preferred_username)` is reported to the
 * profile mirror ([RecordSeenUser], JWT path) as of the token's `iat`. Best-effort: the mirror can
 * never fail an authentication (missing bean, invalid claim or database error are swallowed).
 */
@Component
class KeycloackJwtAuthenticationConverter(
    private val recordSeenUser: ObjectProvider<RecordSeenUser>,
) : JwtAuthenticationConverter {

    private val log = structuredLogger(KeycloackJwtAuthenticationConverter::class)

    override fun convert(jwt: Jwt): AbstractAuthenticationToken {
        fun string(key: String) = (jwt.claims[key] as String)

        val roles = jwt.getClaimAsStringList("roles")
            ?.mapNotNull { runCatching { Role.valueOf(it) }.getOrNull() }
            ?.toSet()
            ?: emptySet()


        val user = AuthenticatedUser(
            id = jwt.subject,
            email = string("email"),
            emailVerified = jwt.getClaimAsBoolean("email_verified"),
            username = string("preferred_username"),
            givenName = string("given_name"),
            familyName = string("family_name"),
            roles = roles
        )

        try {
            recordSeenUser.ifAvailable?.record(user.id, user.username, jwt.issuedAt ?: Instant.now())
        } catch (ex: Exception) {
            log.atWarn {
                message = "Profile sync skipped the token of a request"
                fields(LogFields.USER_ID to user.id, LogFields.ERROR_TYPE to ex.javaClass.simpleName)
            }
        }

        val authorities = roles.map { SimpleGrantedAuthority(it.authority) }

        return JwtAuthenticationToken(
            user = user,
            authorities = authorities,
        )
    }
}
