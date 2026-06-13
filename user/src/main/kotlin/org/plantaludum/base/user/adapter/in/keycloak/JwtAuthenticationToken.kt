package org.plantaludum.base.user.adapter.`in`.keycloak

import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority

class JwtAuthenticationToken(
    val user: AuthenticatedUser,
    authorities: Collection<GrantedAuthority>
): AbstractAuthenticationToken(authorities) {
    init { isAuthenticated = true }
    override fun getCredentials() = null
    override fun getPrincipal() = user
}