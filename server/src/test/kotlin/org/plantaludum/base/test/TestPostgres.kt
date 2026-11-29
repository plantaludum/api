package org.plantaludum.base.test

import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

/**
 * Testcontainers-backed PostgreSQL for tests that boot the whole application context.
 *
 * Every caller gets its own disposable container, so tests stay hermetic: no dependency on the
 * docker-compose dev stack on port 5455, and no state shared between test classes.
 *
 * Two wiring styles exist because the repo has two kinds of full-context tests:
 * - `@SpringBootTest` classes use [registerDatasource] through a `@DynamicPropertySource`.
 * - Tests that boot with `SpringApplicationBuilder` (no Spring test context, hence no
 *   `@DynamicPropertySource`) pass [datasourceArguments] to `run(...)`.
 *
 * In both cases [migrate] must run before the context is created: Spring Boot 4 no longer runs
 * Liquibase on startup, so the schema does not exist otherwise. See docs/liquibase-notes.md and
 * docs/testcontainers.md.
 */
object TestPostgres {

  /**
   * Aligned with `dev/docker-compose.yaml` (`postgres:17`) so the suite runs the same engine as
   * the dev stack. Module persistence tests instantiate their container directly; when the image
   * tag moves, move all of them in the same commit — a mixed-version suite hides version-specific
   * SQL problems.
   */
  const val IMAGE = "postgres:17-alpine"

  /** Starts a fresh PostgreSQL container. The container is reaped by Ryuk when the JVM exits. */
  fun start(): PostgreSQLContainer<*> = PostgreSQLContainer(IMAGE).apply { start() }

  /** Feeds `spring.datasource.*` to a Spring test context. */
  fun registerDatasource(registry: DynamicPropertyRegistry, postgres: PostgreSQLContainer<*>) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl)
    registry.add("spring.datasource.username", postgres::getUsername)
    registry.add("spring.datasource.password", postgres::getPassword)
  }

  /**
   * Same datasource wiring for a plain `SpringApplicationBuilder`: command-line arguments have the
   * highest precedence, so they win over whatever `application.yml` happens to contain.
   */
  fun datasourceArguments(postgres: PostgreSQLContainer<*>): Array<String> = arrayOf(
    "--spring.datasource.url=${postgres.jdbcUrl}",
    "--spring.datasource.username=${postgres.username}",
    "--spring.datasource.password=${postgres.password}",
  )

  /** Applies the master Liquibase changelog to the container. Must run before the context boots. */
  fun migrate(postgres: PostgreSQLContainer<*>) {
    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
      val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
      Liquibase("db/changelog/db.changelog-master.yaml", ClassLoaderResourceAccessor(), database)
        .update(Contexts())
    }
  }
}
