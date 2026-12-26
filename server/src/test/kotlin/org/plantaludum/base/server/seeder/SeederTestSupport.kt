package org.plantaludum.base.server.seeder

import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.base.test.TestPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
    classes = [PlantaludumApplication::class, FakeSecurityConfig::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
abstract class SeederTestSupport {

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
            // The quiz seeders resolve their species in the referential, which `./ingest coldp`
            // fills in a real environment.
            val dataSource = org.springframework.jdbc.datasource.DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            val jdbcTemplate = JdbcTemplate(dataSource)
            // The classes share this database and count every row, so none may see the quizzes of another.
            jdbcTemplate.execute("truncate table quiz, quiz_game, quiz_progression, seeder_history cascade")
            jdbcTemplate.insertSeedReferential()
        }
    }
}