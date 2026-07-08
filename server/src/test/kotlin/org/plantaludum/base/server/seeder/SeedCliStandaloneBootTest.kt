package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

/**
 * Boots the real CLI context (no [org.plantaludum.base.test.BaseWebTest.FakeSecurityConfig], no
 * web server) to prove `./seed` starts without reaching a Keycloak-backed `JwtDecoder`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = [PlantaludumApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("cli")
class SeedCliStandaloneBootTest {

    companion object {
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:16-alpine").apply { start() }

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }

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

    @Autowired lateinit var factory: picocli.CommandLine.IFactory
    @Autowired lateinit var seedCommand: SeedCommand

    @Test
    fun `seed CLI context boots without a JwtDecoder and status runs`() {
        val exit = picocli.CommandLine(seedCommand, factory).execute("status", "--type", "dev")
        assertThat(exit).isEqualTo(0)
    }
}
