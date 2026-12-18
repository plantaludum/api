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

  @Test
  fun `an estimate repeats taxonKey and licence, uses limit 0 and a 414 is a refusal`() = runBlocking {
    val grouped = filter.copy(selection = GbifTaxonSelection.Species(listOf("A1", "B2", "C3")))
    val count = adapter { respond("""{"count":12,"results":[]}""", headers = json) }.estimate(grouped)
    assertThat(count.getOrNull()).isEqualTo(12L)
    val parameters = requests.single().url.parameters
    assertThat(parameters.getAll("taxonKey")).isEqualTo(listOf("A1", "B2", "C3"))
    assertThat(parameters.getAll("license")).isEqualTo(filter.licenses)
    assertThat(parameters["limit"]).isEqualTo("0")
    val tooLong = adapter { respond("", HttpStatusCode.RequestURITooLong) }.estimate(grouped)
    assertThat(tooLong.leftOrNull()!!.status).isEqualTo(414)
  }

  @Test
  fun `the Catalogue of Life diagnosis tells a missing taxon from a valid one`() = runBlocking {
    val single = filter.copy(selection = GbifTaxonSelection.Species(listOf("3W7ZK")))
    assertThat(adapter { respond("", HttpStatusCode.NotFound) }.diagnose(single).getOrNull()).isEqualTo(false)
    assertThat(adapter { respond("""{"id":"3W7ZK"}""", headers = json) }.diagnose(single).getOrNull()).isEqualTo(true)
    assertThat(requests.last().url.encodedPath).isEqualTo("/v2/taxon/${filter.checklistKey}/3W7ZK")
    assertThat(adapter { respond("", HttpStatusCode.BadGateway) }.diagnose(single).leftOrNull()!!.problem).isEqualTo(DownloadProblem.UNAVAILABLE)
  }

  @Test
  fun `the status read requires the same key and keeps the late link and DOI optional`() = runBlocking {
    val pending = adapter { respond("""{"key":"K1","status":"RUNNING"}""", headers = json) }.poll("K1").getOrNull()!!
    assertThat(pending.downloadLink).isEqualTo(null)
    assertThat(pending.doi).isEqualTo(null)
    val other = adapter { respond("""{"key":"K2","status":"SUCCEEDED"}""", headers = json) }.poll("K1")
    assertThat(other.isLeft()).isTrue()
  }

  @Test
  fun `a request body and the history path never log or send a secret outside the Authorization header`() = runBlocking {
    adapter { respond("K1", HttpStatusCode.Created) }.submit(filter)
    val sent = requests.single()
    assertThat(String((sent.body as OutgoingContent.ByteArrayContent).bytes()).contains("secret")).isEqualTo(false)
    assertThat(sent.url.toString().contains("secret")).isEqualTo(false)
  }

  private fun zipBytes(): ByteArray {
    val bytes = java.io.ByteArrayOutputStream()
    java.util.zip.ZipOutputStream(bytes).use { zip ->
      zip.putNextEntry(java.util.zip.ZipEntry("occurrence.txt"))
      zip.write("gbifID\n".toByteArray())
      zip.closeEntry()
    }
    return bytes.toByteArray()
  }

  @Test
  fun `an enrichment archive is streamed privately, verified and published atomically with its SHA-256`(@TempDir dir: Path) = runBlocking {
    val bytes = zipBytes()
    val target = dir.resolve("batch/download.zip")
    val saved = adapter { respond(bytes) }.download("https://api.gbif.org/v1/occurrence/download/request/K1.zip", target, bytes.size.toLong())
    assertThat(saved.getOrNull()!!.sha256).isEqualTo(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)))
    assertThat(Files.exists(dir.resolve("batch/download.zip.part"))).isEqualTo(false)
  }

  @Test
  fun `an incomplete or invalid archive is refused and leaves no partial file`(@TempDir dir: Path) = runBlocking {
    val bytes = zipBytes()
    val url = "https://api.gbif.org/v1/occurrence/download/request/K1.zip"
    val short = adapter { respond(bytes) }.download(url, dir.resolve("a/download.zip"), bytes.size + 10L)
    assertThat(short.leftOrNull()!!.problem).isEqualTo(DownloadProblem.INVALID_ARCHIVE)
    val corrupt = adapter { respond(ByteArray(40) { 3 }) }.download(url, dir.resolve("b/download.zip"), 40)
    assertThat(corrupt.leftOrNull()!!.problem).isEqualTo(DownloadProblem.INVALID_ARCHIVE)
    assertThat(Files.exists(dir.resolve("a/download.zip.part")) || Files.exists(dir.resolve("b/download.zip.part"))).isEqualTo(false)
    assertThat(Files.exists(dir.resolve("a/download.zip")) || Files.exists(dir.resolve("b/download.zip"))).isEqualTo(false)
  }

  @Test
  fun `a declared size above the compressed cap or a foreign link is refused before any transfer`(@TempDir dir: Path) = runBlocking {
    val huge = adapter { respond("") }.download("https://api.gbif.org/x.zip", dir.resolve("c/download.zip"), 6L * 1024 * 1024 * 1024)
    assertThat(huge.leftOrNull()!!.problem).isEqualTo(DownloadProblem.OVERSIZE)
    val foreign = adapter { respond("") }.download("https://evil.example/x.zip", dir.resolve("d/download.zip"), 10)
    assertThat(foreign.leftOrNull()!!.problem).isEqualTo(DownloadProblem.INVALID_ARCHIVE)
    assertThat(requests.size).isEqualTo(0)
  }

  private fun redirectingAdapter(answer: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData): GbifDownloadAdapter {
    val engine = MockEngine { request -> requests += request; answer(request) }
    return GbifDownloadAdapter(
      GbifClient(engine = engine), "https://api.gbif.org", "jdoe", "secret",
      downloadClient = io.ktor.client.HttpClient(engine) { followRedirects = false },
    )
  }

  private val archiveLink = "https://api.gbif.org/v1/occurrence/download/request/K1.zip"

  @Test
  fun `the archive link is followed to a GBIF host, without credentials`(@TempDir dir: Path) = runBlocking {
    val bytes = zipBytes()
    val adapter = redirectingAdapter { request ->
      if (request.url.host == "api.gbif.org") {
        respond("", io.ktor.http.HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://occurrence-download.gbif.org/occurrence/download/K1.zip"))
      } else respond(bytes)
    }
    val saved = adapter.download(archiveLink, dir.resolve("r/download.zip"), bytes.size.toLong())
    assertThat(saved.isRight()).isEqualTo(true)
    assertThat(requests.map { it.url.host }).isEqualTo(listOf("api.gbif.org", "occurrence-download.gbif.org"))
    assertThat(requests.mapNotNull { it.headers[HttpHeaders.Authorization] }).isEqualTo(emptyList())
  }

  @Test
  fun `a redirect to a foreign or clear text address is refused and an endless one stops`(@TempDir dir: Path) = runBlocking {
    for (location in listOf("https://evil.example/x.zip", "http://occurrence-download.gbif.org/x.zip", archiveLink)) {
      requests.clear()
      val refused = redirectingAdapter { respond("", io.ktor.http.HttpStatusCode.Found, headersOf(HttpHeaders.Location, location)) }
        .download(archiveLink, dir.resolve("s/download.zip"), 10)
      assertThat(refused.leftOrNull()!!.problem).isEqualTo(DownloadProblem.INVALID_ARCHIVE)
      assertThat(requests.size).isEqualTo(if (location == archiveLink) 4 else 1)
    }
  }

  @Test
  fun `history matches a predicate that GBIF echoes with its default and empty fields`() = runBlocking {
    val frozen = filter.copy(selection = GbifTaxonSelection.Species(listOf("3W7ZK")))
    val query = adapter {
      val echoed = adapter { respond("") }.predicate(frozen)
        .replace(""""format":"DWCA",""", """"format":"DWCA","creator":"jdoe",""")
        .replace(""""type":"equals",""", """"type":"equals","matchCase":false,"language":null,""")
      respond("""{"endOfRecords":true,"results":[{"key":"echoed","status":"SUCCEEDED","created":"2026-12-15T12:00:15.000+00:00","request":$echoed}]}""", headers = json)
    }
    val result = query.history(frozen, Instant.parse("2026-12-15T12:00:00Z"), Instant.parse("2026-12-15T12:01:00Z"))
    assertThat(result.getOrNull()?.matchingKeys).isEqualTo(setOf("echoed"))
  }
}
