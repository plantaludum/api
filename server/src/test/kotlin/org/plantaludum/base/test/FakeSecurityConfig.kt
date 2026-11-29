package org.plantaludum.base.test

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.security.oauth2.jwt.JwtDecoder

/**
 * Test-only security wiring: the application context expects a [JwtDecoder] built from the
 * Keycloak `issuer-uri`, which no test can reach. [FakeJwtDecoder] stands in, and token
 * registration stays explicit per test.
 *
 * Kept as a top-level [TestConfiguration] (not nested in [BaseWebTest]) so full-context tests that
 * boot through `@SpringBootTest` and through `SpringApplicationBuilder` can share it.
 */
@TestConfiguration
class FakeSecurityConfig {

  @Bean
  @Primary
  fun jwtDecoder(): JwtDecoder = FakeJwtDecoder()
}
