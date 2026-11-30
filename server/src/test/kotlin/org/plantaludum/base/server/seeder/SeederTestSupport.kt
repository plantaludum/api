package org.plantaludum.base.server.seeder

import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.base.test.TestPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
    classes = [PlantaludumApplication::class, FakeSecurityConfig::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["taxon.enrichment.vernacular.top-up-enabled=false"],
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
        }
    }
}