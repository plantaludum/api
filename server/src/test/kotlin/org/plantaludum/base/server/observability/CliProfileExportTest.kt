package org.plantaludum.base.server.observability

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.micrometer.registry.otlp.OtlpMeterRegistry
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.TestPostgres
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer

/**
 * The context of the command line tools, started while the environment asks for export, as a
 * developer who enabled it in `.env` would.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
  classes = [PlantaludumApplication::class],
  webEnvironment = SpringBootTest.WebEnvironment.NONE,
  properties = [
    "OBSERVABILITY_EXPORT_ENABLED=true",
    // The shipped configuration, not the application.yml of the test classpath: the switch is
    // read from the environment by application.yml and forced off by application-cli.yml.
    "spring.config.location=file:src/main/resources/",
  ],
)
@ActiveProfiles("cli")
class CliProfileExportTest {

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

  @Autowired lateinit var context: ApplicationContext

  @Test
  fun `the command line profile turns export off whatever the environment says`() {
    context.environment.getProperty("OBSERVABILITY_EXPORT_ENABLED") shouldBe "true"
    context.environment.getProperty(ObservabilityConfig.EXPORT_ENABLED) shouldBe "false"
    context.getBeanNamesForType(OtlpMeterRegistry::class.java).toList().shouldBeEmpty()
    context.getBeanNamesForType(OtlpHttpLogRecordExporter::class.java).toList().shouldBeEmpty()
    context.containsBean("logExportInstallation") shouldBe false
  }
}
