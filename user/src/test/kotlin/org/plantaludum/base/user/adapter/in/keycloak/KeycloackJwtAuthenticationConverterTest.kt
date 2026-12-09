package org.plantaludum.base.user.adapter.`in`.keycloak

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.application.port.`in`.RecordSeenUser
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Instant

/**
 * The tokens below have the shape of the dev Keycloak realm (`dev/keycloak-dev-setup.sh`): the
 * default realm roles sit in `realm_access.roles`, and the flat `roles` claim is only present
 * when the "flat realm roles" mapper is configured.
 */
class KeycloackJwtAuthenticationConverterTest {

    private val converter = KeycloackJwtAuthenticationConverter(
        StaticListableBeanFactory().getBeanProvider(RecordSeenUser::class.java),
    )

    private fun keycloakToken(flatRoles: List<String>?): Jwt = Jwt.withTokenValue("t")
        .header("alg", "RS256")
        .subject("7107c4db-a03f-42db-aebb-c937442cd7fd")
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(300))
        .claim("email", "dev-user-a@plantaludum.test")
        .claim("email_verified", true)
        .claim("preferred_username", "dev-user-a")
        .claim("given_name", "Dev")
        .claim("family_name", "A")
        .claim("realm_access", mapOf("roles" to listOf("offline_access", "default-roles-plantaludum", "uma_authorization", "USER")))
        .apply { if (flatRoles != null) claim("roles", flatRoles) }
        .build()

    @Test
    fun `the flat roles claim of a configured realm grants ROLE_USER and ignores Keycloak's own roles`() {
        val token = converter.convert(
            keycloakToken(listOf("offline_access", "default-roles-plantaludum", "uma_authorization", "USER")),
        )
        assertThat(token.authorities.map { it.authority }).containsExactly("ROLE_USER")
    }

    @Test
    fun `a token without the flat roles claim grants nothing, so USER endpoints answer 403`() {
        assertThat(converter.convert(keycloakToken(flatRoles = null)).authorities).isEmpty()
    }
}
