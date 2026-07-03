package org.plantaludum.base.test

import io.restassured.RestAssured
import io.restassured.http.ContentType
import io.restassured.response.Response
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
  classes = [PlantaludumApplication::class, BaseWebTest.FakeSecurityConfig::class],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
open class BaseWebTest {

  val log by LoggerDelegate()

  @TestConfiguration
  class FakeSecurityConfig {
    @Bean
    @Primary
    fun jwtDecoder(): JwtDecoder = FakeJwtDecoder()
  }

  companion object {
    // Started eagerly (not via @Testcontainers/@Container) so it is guaranteed running before
    // Spring evaluates any datasource-related @Conditional while building the application
    // context — with the full multi-module @Import graph, that evaluation can happen earlier
    // than @Testcontainers' own lifecycle callback runs. See docs/liquibase-notes.md.
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:16-alpine").apply { start() }

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      registry.add("spring.datasource.url", postgres::getJdbcUrl)
      registry.add("spring.datasource.username", postgres::getUsername)
      registry.add("spring.datasource.password", postgres::getPassword)
    }

    // Spring Boot no longer runs Liquibase migrations automatically on startup (see
    // docs/liquibase-notes.md). Run the master changelog directly against the container
    // before the Spring context boots, same as production schema setup does at build time.
    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/db.changelog-master.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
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

  protected fun get(path: String, token: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
    }.get(path)

  protected fun post(path: String, body: Any, token: String? = null): Response =
    RestAssured.given().baseUri("http://localhost:$port").apply {
      token?.let { header("Authorization", "Bearer $it") }
    }
      .contentType(ContentType.JSON)
      .body(body)
      .post(path)
}
