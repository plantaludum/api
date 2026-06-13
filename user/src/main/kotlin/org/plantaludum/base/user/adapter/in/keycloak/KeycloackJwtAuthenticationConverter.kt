package org.plantaludum.base.user.adapter.`in`.keycloak

import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.JwtAuthenticationConverter
import org.plantaludum.base.user.application.port.`in`.Role
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component

@Component
class KeycloackJwtAuthenticationConverter: JwtAuthenticationConverter {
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

        val authorities = roles.map { SimpleGrantedAuthority(it.authority) }

        return JwtAuthenticationToken(
            user = user,
            authorities = authorities,
        )
    }
}