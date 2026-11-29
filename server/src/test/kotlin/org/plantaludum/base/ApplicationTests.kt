package org.plantaludum.base

import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.base.test.TestPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

@SpringBootTest(
  classes = [PlantaludumApplication::class, FakeSecurityConfig::class],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class ApplicationTests {

  companion object {
    // Started eagerly so the datasource is available before Spring evaluates datasource
    // conditions for the multi-module import graph. See docs/testcontainers.md.
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = TestPostgres.start()

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      TestPostgres.registerDatasource(registry, postgres)
    }

    @JvmStatic
    @BeforeAll
    fun migrate() {
      TestPostgres.migrate(postgres)
    }
  }

  @Test
  fun contextLoads() {}

}
