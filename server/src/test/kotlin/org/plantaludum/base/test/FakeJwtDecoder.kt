package org.plantaludum.base.test

import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtValidationException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Test-only [JwtDecoder]: no autoconfigured decoder is available in tests (there is no
 * reachable Keycloak instance), and this project excludes Mockito, so tokens are registered
 * up front and looked up by value instead of being cryptographically verified.
 */
class FakeJwtDecoder : JwtDecoder {
  private val tokens = ConcurrentHashMap<String, Jwt>()
  private val expired = ConcurrentHashMap.newKeySet<String>()

  fun register(tokenValue: String, jwt: Jwt) {
    tokens[tokenValue] = jwt
  }

  /** Makes [tokenValue] fail as an expired token fails in the real decoder, registered or not. */
  fun expire(tokenValue: String) {
    expired += tokenValue
  }

  override fun decode(token: String): Jwt {
    if (token in expired) {
      val error = OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Jwt expired at ${Instant.now().minusSeconds(60)}", null)
      throw JwtValidationException(error.description, listOf(error))
    }
    return tokens[token] ?: throw BadJwtException("Unknown test token: $token")
  }

  companion object {
    fun jwt(
      tokenValue: String,
      subject: String = "test-user",
      email: String = "$subject@plantaludum.local",
      username: String = subject,
      roles: List<String> = emptyList(),
    ): Jwt = Jwt.withTokenValue(tokenValue)
      .header("alg", "RS256")
      .subject(subject)
      .issuer("http://localhost:8095/realms/plantaludum")
      .issuedAt(Instant.now().minusSeconds(30))
      .expiresAt(Instant.now().plusSeconds(900))
      .claim("email", email)
      .claim("email_verified", true)
      .claim("preferred_username", username)
      .claim("given_name", "Test")
      .claim("family_name", "User")
      .claim("roles", roles)
      .build()
  }
}
