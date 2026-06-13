package org.plantaludum.base.web.integration.user

import org.plantaludum.base.test.BaseWebTest
//import org.mockito.Mockito

class ResourceServerSecurityTest : BaseWebTest() {
//
//  @MockitoBean
//  lateinit var jwtDecoder: JwtDecoder
//
//  @BeforeEach
//  fun setupJwtDecoder() {
//    Mockito.reset(jwtDecoder)
//
//    Mockito.`when`(jwtDecoder.decode("token-admin")).thenReturn(jwt("token-admin", realmRoles = listOf("admin")))
//    Mockito.`when`(jwtDecoder.decode("token-billing")).thenReturn(jwt("token-billing", clientRoles = mapOf("billing" to listOf("read"))))
//    Mockito.`when`(jwtDecoder.decode("token-sales")).thenReturn(jwt("token-sales", groups = listOf("/sales")))
//    Mockito.`when`(jwtDecoder.decode("token-user")).thenReturn(jwt("token-user"))
//    Mockito.`when`(jwtDecoder.decode("token-invalid")).thenThrow(BadJwtException("Token is invalid"))
//  }
//
//  @Test
//  fun `anonymous user cannot access protected endpoint`() {
//    get("/api/user/me")
//      .then()
//      .statusCode(401)
//  }
//
//  @Test
//  fun `invalid token is rejected`() {
//    get("/api/user/me", "token-invalid")
//      .then()
//      .statusCode(401)
//  }
//
//  @Test
//  fun `authenticated user without required role cannot access admin`() {
//    get("/api/user/admin", "token-user")
//      .then()
//      .statusCode(403)
//  }
//
//  @Test
//  fun `authenticated user with admin role can access admin endpoint`() {
//    get("/api/user/admin", "token-admin")
//      .then()
//      .statusCode(200)
//  }
//
//  @Test
//  fun `authenticated user without client authority cannot access billing`() {
//    get("/api/user/billing", "token-user")
//      .then()
//      .statusCode(403)
//  }
//
//  @Test
//  fun `authenticated user with client authority can access billing`() {
//    get("/api/user/billing", "token-billing")
//      .then()
//      .statusCode(200)
//  }
//
//  @Test
//  fun `authenticated user without group cannot access sales`() {
//    get("/api/user/sales", "token-user")
//      .then()
//      .statusCode(403)
//  }
//
//  @Test
//  fun `authenticated user with group can access sales`() {
//    get("/api/user/sales", "token-sales")
//      .then()
//      .statusCode(200)
//  }
//
//  @Test
//  fun `authenticated user can access current user profile`() {
//    val response = get("/api/user/me", "token-billing")
//      .then()
//      .statusCode(200)
//      .extract()
//
//    assertThat(response.jsonPath().getString("user.id")).isEqualTo("test-user")
//    assertThat(response.jsonPath().getString("user.username")).isEqualTo("test-user")
//    assertThat(response.jsonPath().getString("authorization.clientRoles[0].client")).isEqualTo("billing")
//  }
//
//  @Test
//  fun `public endpoint remains accessible without token`() {
//    get("/public/info")
//      .then()
//      .statusCode(200)
//  }
//
//  private fun jwt(
//    tokenValue: String,
//    realmRoles: List<String> = emptyList(),
//    clientRoles: Map<String, List<String>> = emptyMap(),
//    groups: List<String> = emptyList(),
//  ): Jwt {
//    val builder = Jwt.withTokenValue(tokenValue)
//      .header("alg", "RS256")
//      .subject("test-user")
//      .issuer("http://localhost:8090/realms/plantaludum")
//      .issuedAt(Instant.now().minusSeconds(30))
//      .expiresAt(Instant.now().plusSeconds(900))
//      .claim("email", "test-user@plantaludum.local")
//      .claim("preferred_username", "test-user")
//
//    if (realmRoles.isNotEmpty()) {
//      builder.claim("realm_access", mapOf("roles" to realmRoles))
//    }
//    if (clientRoles.isNotEmpty()) {
//      builder.claim(
//        "resource_access",
//        clientRoles.mapValues { (_, roles) -> mapOf("roles" to roles) }
//      )
//    }
//    if (groups.isNotEmpty()) {
//      builder.claim("groups", groups)
//    }
//
//    return builder.build()
//  }
}
