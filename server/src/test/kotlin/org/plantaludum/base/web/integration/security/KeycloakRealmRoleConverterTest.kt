package org.plantaludum.base.web.integration.security

//import org.plantaludum.base.server.config.KeycloakRealmRoleConverter

class KeycloakRealmRoleConverterTest {
//
//  private val converter = KeycloakRealmRoleConverter()
//
//  @Test
//  fun `extracts realm roles from jwt and prefixes with ROLE_`() {
//    val jwt = jwtWithClaims(
//      mapOf("realm_access" to mapOf("roles" to listOf("nice", "admin")))
//    )
//
//    val authorities = converter.convert(jwt)
//
//    assertThat(authorities.map(GrantedAuthority::getAuthority))
//      .containsExactlyInAnyOrder("ROLE_nice", "ROLE_admin")
//  }
//
//  @Test
//  fun `returns empty list when realm roles claim is missing`() {
//    val jwt = jwtWithClaims(emptyMap())
//
//    val authorities = converter.convert(jwt)
//
//    assertThat(authorities).isEmpty()
//  }
//
//  @Test
//  fun `extracts client roles from resource access`() {
//    val jwt = jwtWithClaims(
//      mapOf(
//        "resource_access" to mapOf(
//          "billing" to mapOf("roles" to listOf("read", "write"))
//        )
//      )
//    )
//
//    val authorities = converter.convert(jwt)
//
//    assertThat(authorities.map(GrantedAuthority::getAuthority))
//      .containsExactlyInAnyOrder("CLIENT_billing_read", "CLIENT_billing_write")
//  }
//
//  @Test
//  fun `extracts groups too`() {
//    val jwt = jwtWithClaims(
//      mapOf(
//        "groups" to listOf("/sales", "/finance"),
//        "realm_access" to mapOf("roles" to listOf("nice", "admin")),
//        "resource_access" to mapOf(
//          "billing" to mapOf("roles" to listOf("read", "write"))
//        )
//      )
//    )
//
//    val authorities = converter.convert(jwt)
//
//    assertThat(authorities.map(GrantedAuthority::getAuthority))
//      .containsExactlyInAnyOrder(
//        "ROLE_nice",
//        "ROLE_admin",
//        "CLIENT_billing_read",
//        "CLIENT_billing_write",
//        "GROUP_/sales",
//        "GROUP_/finance",
//      )
//  }
//
//  private fun jwtWithClaims(claims: Map<String, Any>): Jwt {
//    val builder = Jwt.withTokenValue("test-token")
//      .header("alg", "RS256")
//      .subject("subject")
//      .issuedAt(Instant.now().minusSeconds(30))
//      .expiresAt(Instant.now().plusSeconds(300))
//
//    claims.forEach { (key, value) -> builder.claim(key, value) }
//
//    return builder.build()
//  }
}
