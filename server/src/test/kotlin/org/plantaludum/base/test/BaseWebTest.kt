package org.plantaludum.base.test

import io.restassured.RestAssured
import io.restassured.http.ContentType
import io.restassured.response.Response
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
  classes = [PlantaludumApplication::class, FakeSecurityConfig::class],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
open class BaseWebTest {

  val log by LoggerDelegate()

  companion object {
    // Started eagerly (not via @Testcontainers/@Container) so it is guaranteed running before
    // Spring evaluates any datasource-related @Conditional while building the application
    // context — with the full multi-module @Import graph, that evaluation can happen earlier
    // than @Testcontainers' own lifecycle callback runs. See docs/testcontainers.md.
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = TestPostgres.start()

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      TestPostgres.registerDatasource(registry, postgres)
    }

    // Spring Boot no longer runs Liquibase migrations automatically on startup (see
    // docs/liquibase-notes.md). Run the master changelog directly against the container
    // before the Spring context boots, same as production schema setup does at build time.
    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      TestPostgres.migrate(postgres)
    }
  }

  @LocalServerPort
  var port: Int = 0

  @Autowired
  private lateinit var jwtDecoder: JwtDecoder

  /** Registers a fake bearer token the running app will accept, and returns its value. */
  protected fun tokenFor(
    tokenValue: String,
    subject: String = tokenValue,
    username: String = subject,
    roles: List<String> = emptyList(),
  ): String {
    (jwtDecoder as FakeJwtDecoder).register(tokenValue, FakeJwtDecoder.jwt(tokenValue, subject = subject, username = username, roles = roles))
    return tokenValue
  }

  /** Registers a token that was valid and has expired, and returns its value. */
  protected fun expiredTokenFor(tokenValue: String, roles: List<String> = emptyList()): String {
    tokenFor(tokenValue, roles = roles)
    (jwtDecoder as FakeJwtDecoder).expire(tokenValue)
    return tokenValue
  }

  protected fun get(path: String, token: String? = null, acceptLanguage: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
      acceptLanguage?.let { header("Accept-Language", it) }
    }.get(path)

  protected fun post(path: String, body: Any, token: String? = null, acceptLanguage: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
      acceptLanguage?.let { header("Accept-Language", it) }
    }
      .contentType(ContentType.JSON)
      .body(body)
      .post(path)

  /** [body] is sent as it is when it is a String, so that a test can send invalid JSON; null sends no body. */
  protected fun put(path: String, body: Any?, token: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
      body?.let { body(it) }
    }
      .contentType(ContentType.JSON)
      .put(path)

  protected fun delete(path: String, token: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
    }.delete(path)
}
