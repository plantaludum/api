package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.TestPostgres
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

/**
 * Boots the real CLI context (no [org.plantaludum.base.test.FakeSecurityConfig], no
 * web server) to prove `./seed` starts without reaching a Keycloak-backed `JwtDecoder`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = [PlantaludumApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("cli")
class SeedCliStandaloneBootTest {

    companion object {
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = TestPostgres.start()

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            TestPostgres.registerDatasource(registry, postgres)
        }

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            TestPostgres.migrate(postgres)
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
