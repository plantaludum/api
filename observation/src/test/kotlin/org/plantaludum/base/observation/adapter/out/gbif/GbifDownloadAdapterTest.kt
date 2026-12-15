package org.plantaludum.base.observation.adapter.out.gbif

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.gbif.sdk.GbifClient
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.time.Duration
import java.time.Instant

class GbifDownloadAdapterTest {

  private val filter = GbifOccurrenceFilter(
    datasetKey = "7a3679ef-5582-4aaa-81f0-8c2545cafc81",
    rootTaxonKey = "P",
    checklistKey = "7ddf754f-d193-4cc9-b351-99906754a03b",
    licenses = listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"),
  )

  private val requests = mutableListOf<HttpRequestData>()

  private fun adapter(user: String = "jdoe", password: String = "secret", answer: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData): GbifDownloadAdapter {
    val engine = MockEngine { request -> requests += request; answer(request) }
    return GbifDownloadAdapter(GbifClient(engine = engine), "https://api.gbif.org", user, password)
  }

  private val json = headersOf(HttpHeaders.ContentType, "application/json")

  @Test
  fun `the predicate selects the dataset, the Plantae root in the Catalogue of Life, still images, present records and reusable licences`() {
    val predicate = adapter { respond("") }.predicate(filter)

    assertThat(predicate).isEqualTo(
      """{"format":"DWCA","sendNotification":false,"checklistKey":"7ddf754f-d193-4cc9-b351-99906754a03b",""" +
        """"predicate":{"type":"and","predicates":[""" +
        """{"type":"equals","key":"DATASET_KEY","value":"7a3679ef-5582-4aaa-81f0-8c2545cafc81"},""" +
        """{"type":"equals","key":"TAXON_KEY","value":"P","checklistKey":"7ddf754f-d193-4cc9-b351-99906754a03b"},""" +
        """{"type":"equals","key":"MEDIA_TYPE","value":"StillImage"},""" +
        """{"type":"equals","key":"OCCURRENCE_STATUS","value":"PRESENT"},""" +
        """{"type":"in","key":"LICENSE","values":["CC0_1_0","CC_BY_4_0","CC_BY_NC_4_0"]}]}}""",
    )
  }

  @Test
  fun `ambiguous submission has no key and only one POST`() = runBlocking {
    val outcome = adapter { respond("private echo", HttpStatusCode.ServiceUnavailable) }.submit(filter)
    assertThat(outcome.leftOrNull()?.problem).isEqualTo(DownloadProblem.UNCERTAIN)
    assertThat(requests.size).isEqualTo(1)
  }

  @Test
  fun `explicit quota preserves Retry-After without a second POST`() = runBlocking {
    val outcome = adapter {
      respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "123"))
    }.submit(filter)
    assertThat(outcome.leftOrNull()?.problem).isEqualTo(DownloadProblem.QUOTA)
    assertThat(outcome.leftOrNull()?.retryAfter).isEqualTo(Duration.ofSeconds(123))
    assertThat(requests.size).isEqualTo(1)
  }

  @Test
  fun `history checks account, predicate and creation window across pages`() = runBlocking {
    val frozen = filter.copy(selection = GbifTaxonSelection.Species(listOf("3W7ZK", "3BQFW")))
    val query = adapter { request ->
      val predicate = adapter { respond("") }.predicate(frozen).replace(""""format":"DWCA",""", """"format":"DWCA","creator":"jdoe",""")
      val second = request.url.parameters["offset"] != "0"
      val creator = if (second) predicate else predicate.replace("jdoe", "someone")
      val key = if (second) "same-filter" else "other-account"
      respond(
        """{"endOfRecords":$second,"results":[{"key":"$key","status":"SUCCEEDED","created":"2026-12-15T12:00:15Z","request":$creator}]}""",
        headers = json,
      )
    }

    val result = query.history(frozen, Instant.parse("2026-12-15T12:00:00Z"), Instant.parse("2026-12-15T12:01:00Z"))
    assertThat(result.getOrNull()?.matchingKeys).isEqualTo(setOf("same-filter"))
    assertThat(requests.map { it.url.parameters["offset"] }).isEqualTo(listOf("0", "1"))
  }

  @Test
  fun `a single species uses an IN filter in the same checklist as the archive`() {
    val grouped = filter.copy(
      datasetKey = "50c9509d-22c7-4a22-a47d-8c48425ef4a7",
      selection = GbifTaxonSelection.Species(listOf("3W7ZK", "3W7ZK")),
    )
    val predicate = adapter { respond("") }.predicate(grouped)

    assertThat(predicate).contains(
      """{"type":"in","key":"TAXON_KEY","values":["3W7ZK"],"checklistKey":"${filter.checklistKey}"}""",
    )
  }

  @Test
  fun `a request posts the predicate with Basic authentication and returns the key`() {
    val key = runBlocking { adapter { respond("0001234-261213120000000", HttpStatusCode.Created) }.request(filter) }.getOrNull()

    assertThat(key).isEqualTo("0001234-261213120000000")
    val sent = requests.single()
    assertThat(sent.url.toString()).isEqualTo("https://api.gbif.org/v1/occurrence/download/request")
    assertThat(sent.headers[HttpHeaders.Authorization]).isEqualTo("Basic " + Base64.getEncoder().encodeToString("jdoe:secret".toByteArray()))
    assertThat(String((sent.body as OutgoingContent.ByteArrayContent).bytes())).contains("\"TAXON_KEY\"")
  }

  @Test
  fun `a request without an account fails before calling GBIF`() {
    val result = runBlocking { adapter(user = "", password = "") { respond("") }.request(filter) }

    assertThat(result.isLeft()).isTrue()
    assertThat(requests.size).isEqualTo(0)
  }

  @Test
  fun `a refused request reports the HTTP status`() {
    val result = runBlocking { adapter { respond("bad credentials", HttpStatusCode.Unauthorized) }.request(filter) }

    assertThat(result.leftOrNull()!!.message).contains("401")
  }

  @Test
  fun `reads the status, size, record count and link of a download`() {
    val body = """{"key":"K1","status":"SUCCEEDED","totalRecords":2592699,"size":943456789,"downloadLink":"https://api.gbif.org/v1/occurrence/download/request/K1.zip","doi":"10.15468/dl.abcd"}"""
    val status = runBlocking { adapter { respond(body, headers = json) }.status("K1") }.getOrNull()!!

    assertThat(status.status).isEqualTo("SUCCEEDED")
    assertThat(status.totalRecords).isEqualTo(2_592_699L)
    assertThat(status.sizeBytes).isEqualTo(943_456_789L)
    assertThat(status.doi).isEqualTo("10.15468/dl.abcd")
  }

  @Test
  fun `counts with the same filter as the download, through the occurrence search`() {
    val count = runBlocking {
      adapter { respond("""{"offset":0,"limit":0,"endOfRecords":false,"count":2592699,"results":[]}""", headers = json) }.count(filter)
    }.getOrNull()

    assertThat(count).isEqualTo(2_592_699L)
    val parameters = requests.single().url.parameters
    assertThat(parameters["datasetKey"]).isEqualTo(filter.datasetKey)
    assertThat(parameters["taxonKey"]).isEqualTo("P")
    assertThat(parameters["checklistKey"]).isEqualTo(filter.checklistKey)
    assertThat(parameters["mediaType"]).isEqualTo("StillImage")
    assertThat(parameters["limit"]).isEqualTo("0")
    assertThat(parameters.getAll("license")).isEqualTo(filter.licenses)
  }

  @Test
  fun `saves the archive under its final name only once complete`(@TempDir dir: Path) {
    val target = dir.resolve("out/K1.zip")
    val size = runBlocking { adapter { respond(ByteArray(1000) { 7 }) }.save("https://api.gbif.org/K1.zip", target) }.getOrNull()

    assertThat(size).isEqualTo(1000L)
    assertThat(Files.size(target)).isEqualTo(1000L)
    assertThat(Files.exists(dir.resolve("out/K1.zip.part"))).isEqualTo(false)
  }
}
