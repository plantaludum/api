package org.plantaludum.base.server.observability

import ch.qos.logback.classic.Level
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.micrometer.registry.otlp.OtlpMeterRegistry
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.probe.application.port.`in`.PROBE_LOGGER
import org.plantaludum.base.probe.application.port.`in`.PROBE_PATH
import org.plantaludum.base.probe.application.port.`in`.ProbeConfig
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean

/**
 * Export turned on, towards a collector address where nothing listens. A second, in-memory
 * exporter shows what the API would have sent.
 */
// This context is used by no other class. Closing it gives its database connections back: the
// cached contexts of the suite share one PostgreSQL container and its connection limit.
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
  classes = [
    PlantaludumApplication::class,
    FakeSecurityConfig::class,
    ProbeConfig::class,
    ExportEnabledTest.InMemoryExport::class,
  ],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
  properties = [
    "plantaludum.observability.export.enabled=true",
    "plantaludum.observability.export.collector-url=http://127.0.0.1:1",
    "management.otlp.metrics.export.step=2s",
    "plantaludum.observability.export.error-log-interval-seconds=5",
    "plantaludum.build.version=1.4.2-test",
    "plantaludum.build.commit=0123456789abcdef0123456789abcdef01234567",
    // The test classpath has a logback-test.xml, which would hide the shipped configuration.
    "logging.config=classpath:logback-spring.xml",
  ],
)
class ExportEnabledTest : BaseWebTest() {

  @TestConfiguration
  class InMemoryExport {
    @Bean
    fun inMemoryLogRecordExporter(): InMemoryLogRecordExporter = InMemoryLogRecordExporter.create()
  }

  @Autowired lateinit var context: ApplicationContext
  @Autowired lateinit var exported: InMemoryLogRecordExporter

  @Test
  fun `the switch creates the metrics and the logs exporters`() {
    context.getBeanNamesForType(OtlpMeterRegistry::class.java).toList().shouldNotBeEmpty()
    context.getBeanNamesForType(OtlpHttpLogRecordExporter::class.java).toList().shouldNotBeEmpty()
    context.getBeanNamesForType(LogRecordExporter::class.java).size shouldBe 2
  }

  @Test
  fun `an exported record carries its fields, its context, its trace, the service and its build`() {
    get(PROBE_PATH, tokenFor("export-token", subject = "user-42")).then().statusCode(200)

    val record = awaitRecord { it.isProbe("persistence") && it.attribute(LogFields.USER_ID) == "user-42" }

    record.attributes.asMap().entries.single { it.key.key == "probe.value" }.value.toString() shouldBe "1"
    record.attribute(LogFields.MODULE) shouldBe "probe"
    record.attribute(LogFields.USE_CASE) shouldBe "probe"
    record.spanContext.traceId.shouldNotBeBlank()
    record.spanContext.isValid shouldBe true
    record.resource.attribute("service.name") shouldBe "plantaludum-api"
    record.resource.attribute("deployment.environment.name") shouldBe "dev"
    record.resource.attribute("service.version") shouldBe "1.4.2-test"
    record.resource.attribute("vcs.ref.head.revision") shouldBe "0123456789abcdef0123456789abcdef01234567"
  }

  @Test
  fun `no exported record contains the bearer token`() {
    val token = tokenFor("bearer-value-that-must-stay-private", subject = "user-44")
    get(PROBE_PATH, token).then().statusCode(200)
    get("/api/v1/quizzes/search", token).then().statusCode(200)
    awaitRecord { it.isProbe("controller after") && it.attribute(LogFields.USER_ID) == "user-44" }

    val leaking = exported.finishedLogRecordItems.filter {
      "${it.bodyValue?.asString()} ${it.attributes}".contains(token)
    }
    leaking shouldBe emptyList()
  }

  @Test
  fun `an unreachable collector does not fail requests and its errors do not follow the records`() {
    LogCapture("io.opentelemetry").use { openTelemetry ->
      LogCapture("io.micrometer.registry.otlp").use { micrometer ->
        repeat(40) { get(PROBE_PATH).then().statusCode(200) }

        // Long enough for several metric pushes and for the log batches to exhaust their retries.
        Thread.sleep(15_000)
        get(PROBE_PATH).then().statusCode(200)

        val probeRecords = exported.finishedLogRecordItems.count { it.instrumentationScopeInfo.name == PROBE_LOGGER }
        val metricsErrors = micrometer.records.count { it.level.isGreaterOrEqual(Level.WARN) }
        val logsErrors = openTelemetry.records.count { it.level.isGreaterOrEqual(Level.WARN) }
        // Records wait in a bounded queue while a batch is retried, so not all of them are out yet.
        probeRecords shouldBeGreaterThanOrEqual 40
        // Seven metric pushes and several log batches failed during the wait. Each exporter may
        // report once per interval of five seconds: failures are visible, and they are few.
        (metricsErrors + logsErrors) shouldBeGreaterThanOrEqual 1
        metricsErrors shouldBeLessThan 5
        logsErrors shouldBeLessThan 5
      }
    }
  }

  private fun awaitRecord(match: (LogRecordData) -> Boolean): LogRecordData {
    val deadline = System.currentTimeMillis() + 20_000
    while (System.currentTimeMillis() < deadline) {
      exported.finishedLogRecordItems.firstOrNull(match)?.let { return it }
      Thread.sleep(100)
    }
    error("no matching record among ${exported.finishedLogRecordItems.size} exported records")
  }

  private fun LogRecordData.isProbe(message: String) =
    instrumentationScopeInfo.name == PROBE_LOGGER && bodyValue?.asString() == message

  private fun LogRecordData.attribute(name: String): String? =
    attributes.get(AttributeKey.stringKey(name))

  private fun io.opentelemetry.sdk.resources.Resource.attribute(name: String): String? =
    getAttribute(AttributeKey.stringKey(name))
}
