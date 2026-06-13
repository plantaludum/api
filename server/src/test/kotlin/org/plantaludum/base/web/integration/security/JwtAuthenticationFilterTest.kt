package org.plantaludum.base.web.integration.security

internal class JwtAuthenticationFilterTest {
//  private val username = "test"
//  private val tokenService = JwtTokenService(JwtProperties())
//
//  @BeforeEach
//  fun clearSecurityContext() {
//    SecurityContextHolder.clearContext()
//  }
//
//  @AfterEach
//  fun cleanupSecurityContext() {
//    SecurityContextHolder.clearContext()
//  }
//
//  @Test
//  fun testFilter() {
//    val userDetails = User(username, "password", emptyList())
//    val request = requestWithToken(tokenFor(userDetails))
//    val response = MockHttpServletResponse()
//    val chain = MockFilterChain()
//    val filter = JwtTokenAuthenticationFilter(tokenService, FixedUserDetailsService(userDetails))
//
//    filter.doFilter(request, response, chain)
//
//    val authentication = SecurityContextHolder.getContext().authentication
//    assertThat(chain.request).isNotNull()
//    assertThat(authentication).isNotNull()
//    assertThat(authentication?.name).isEqualTo(username)
//  }
//
//  @Test
//  fun testFilterWithNoToken() {
//    val request = MockHttpServletRequest()
//    val response = MockHttpServletResponse()
//    val chain = MockFilterChain()
//    val filter = JwtTokenAuthenticationFilter(tokenService, ThrowingUserDetailsService())
//
//    filter.doFilter(request, response, chain)
//
//    assertThat(chain.request).isNotNull()
//    assertThat(SecurityContextHolder.getContext().authentication).isNull()
//  }
//
//  @Test
//  fun testFilterWithMalformedAuthorizationHeader() {
//    val request = MockHttpServletRequest().apply {
//      addHeader(HttpHeaders.AUTHORIZATION, "Token not-a-bearer-token")
//    }
//    val response = MockHttpServletResponse()
//    val chain = MockFilterChain()
//    val filter = JwtTokenAuthenticationFilter(tokenService, ThrowingUserDetailsService())
//
//    filter.doFilter(request, response, chain)
//
//    assertThat(chain.request).isNotNull()
//    assertThat(SecurityContextHolder.getContext().authentication).isNull()
//  }
//
//  private fun tokenFor(userDetails: UserDetails): String =
//    tokenService.generateToken(userDetails.username, userDetails.authorities)
//
//  private fun requestWithToken(token: String) = MockHttpServletRequest().apply {
//    addHeader(HttpHeaders.AUTHORIZATION, "Bearer $token")
//  }
//
//  private class FixedUserDetailsService(
//    private val userDetails: UserDetails
//  ) : UserDetailsService {
//    override fun loadUserByUsername(username: String): UserDetails = userDetails
//  }
//
//  private class ThrowingUserDetailsService : UserDetailsService {
//    override fun loadUserByUsername(username: String): UserDetails {
//      error("UserDetailsService should not be called when no token is present")
//    }
//  }
}
