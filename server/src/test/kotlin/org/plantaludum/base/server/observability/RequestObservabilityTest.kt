package org.plantaludum.base.server.observability

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContain
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.observation.ObservationRegistry
import io.micrometer.registry.otlp.OtlpMeterRegistry
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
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
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.fields
import org.plantaludum.common.observability.Observability
import org.plantaludum.common.observability.ObservationNames
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import org.springframework.context.ApplicationContext
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient

private const val TRACE_ID = "traceId"
private val PROBE_RECORDS = listOf("controller before", "use case", "persistence", "controller after")

// This context is used by no other class. Closing it gives its database connections back: the
// cached contexts of the suite share one PostgreSQL container and its connection limit.
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
  classes = [PlantaludumApplication::class, FakeSecurityConfig::class, ProbeConfig::class],
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
class RequestObservabilityTest : BaseWebTest() {

  @Autowired lateinit var context: ApplicationContext
  @Autowired lateinit var observationRegistry: ObservationRegistry
  @Autowired lateinit var meterRegistry: MeterRegistry

  private lateinit var capture: LogCapture

  @BeforeEach
  fun startCapture() {
    capture = LogCapture(PROBE_LOGGER)
  }

  @AfterEach
  fun stopCapture() {
    capture.close()
  }

  @Test
  fun `nothing is exported unless the switch is on`() {
    context.getBeanNamesForType(OtlpMeterRegistry::class.java).toList().shouldBeEmpty()
    context.getBeanNamesForType(OtlpHttpLogRecordExporter::class.java).toList().shouldBeEmpty()
    context.containsBean("logExportInstallation") shouldBe false
  }

  @Test
  fun `a call made with the injected HTTP client builder is measured`() {
    val builder = context.getBean(RestClient.Builder::class.java)
    val server = MockRestServiceServer.bindTo(builder).build()
    server.expect(requestTo("http://directory.test/things/7")).andRespond(withSuccess())

    builder.baseUrl("http://directory.test").build().get().uri("/things/{id}", 7).retrieve().toBodilessEntity()

    val timer = meterRegistry.find("http.client.requests").tag("uri", "/things/{id}").timer()
    timer.shouldNotBeNull().count() shouldBe 1
  }

  @Test
  fun `use cases are measured by the registry of the server`() {
    Observability.registry shouldBeSameInstanceAs observationRegistry
  }

  @Test
  fun `the records of one request share one trace, from the controller to the persistence thread`() {
    get(PROBE_PATH).then().statusCode(200)
    val first = probeRecords().map { it.context[TRACE_ID].shouldNotBeNull() }
    capture.close()
    capture = LogCapture(PROBE_LOGGER)
    get(PROBE_PATH).then().statusCode(200)
    val second = probeRecords().map { it.context[TRACE_ID].shouldNotBeNull() }

    first.distinct() shouldHaveSize 1
    second.distinct() shouldHaveSize 1
    first.first() shouldNotBe second.first()
  }

  @Test
  fun `the records of an authenticated request carry the caller identifier and no other identity`() {
    val token = tokenFor("observability-token", subject = "user-42", username = "jane")

    get(PROBE_PATH, token).then().statusCode(200)

    probeRecords().forEach { record ->
      record.context.shouldContain(LogFields.USER_ID, "user-42")
      val text = record.formattedMessage + record.context + record.fields
      (text.contains("jane") || text.contains("@") || text.contains(token)) shouldBe false
    }
  }

  @Test
  fun `the records of an anonymous request carry no caller identifier, also right after an authenticated one`() {
    get(PROBE_PATH, tokenFor("observability-token-2", subject = "user-43")).then().statusCode(200)
    capture.close()
    capture = LogCapture(PROBE_LOGGER)

    repeat(20) { get(PROBE_PATH).then().statusCode(200) }

    capture.records shouldHaveSize 20 * PROBE_RECORDS.size
    capture.records.forEach { it.context.shouldNotContainKey(LogFields.USER_ID) }
  }

  @Test
  fun `the records of a use case carry its module and its name`() {
    get(PROBE_PATH).then().statusCode(200)

    listOf("use case", "persistence").forEach { message ->
      capture.record(message).context.let {
        it.shouldContain(LogFields.MODULE, "probe")
        it.shouldContain(LogFields.USE_CASE, "probe")
      }
    }
    listOf("controller before", "controller after").forEach { message ->
      capture.record(message).context.shouldNotContainKey(LogFields.USE_CASE)
    }
    capture.record("persistence").fields shouldBe mapOf("probe.value" to 1)
  }

  @Test
  fun `a use case called through an endpoint is timed with its module, name and outcome`() {
    get(PROBE_PATH).then().statusCode(200)
    get("/api/v1/quizzes/search").then().statusCode(200)

    useCaseCount("probe", "probe") shouldNotBe 0L
    useCaseCount("quiz", "searchQuizzes") shouldNotBe 0L
  }

  @Test
  fun `a request is counted under its route template`() {
    get("/api/v1/quizzes/00000000-0000-0000-0000-000000000000/detail")

    // The server stops its timer after the response has left, so the client can be ahead of it.
    fun routes() = meterRegistry.find("http.server.requests").timers().mapNotNull { it.id.getTag("uri") }
    val deadline = System.currentTimeMillis() + 5_000
    while ("/api/v1/quizzes/{id}/detail" !in routes() && System.currentTimeMillis() < deadline) Thread.sleep(20)
    val routes = routes()
    routes.contains("/api/v1/quizzes/{id}/detail") shouldBe true
    routes.none { it.contains("00000000") } shouldBe true
  }

  private fun probeRecords() = PROBE_RECORDS.map { capture.record(it) }

  private fun useCaseCount(module: String, useCase: String): Long =
    meterRegistry.find(ObservationNames.USE_CASE)
      .tag(ObservationNames.MODULE_KEY, module)
      .tag(ObservationNames.USE_CASE_KEY, useCase)
      .tag(ObservationNames.OUTCOME_KEY, ObservationNames.OUTCOME_SUCCESS)
      .timer()?.count() ?: 0L
}
