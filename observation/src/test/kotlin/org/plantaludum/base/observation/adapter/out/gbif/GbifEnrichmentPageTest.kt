package org.plantaludum.base.observation.adapter.out.gbif

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.gbif.sdk.GbifClient
import java.time.Duration

private const val COL = "7ddf754f-d193-4cc9-b351-99906754a03b"
private val JSON = Headers.build { append(HttpHeaders.ContentType, "application/json") }

class GbifEnrichmentPageTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun adapter(status: HttpStatusCode = HttpStatusCode.OK, headers: Headers = JSON, body: String): GbifOccurrenceClientAdapter {
        val engine = MockEngine { request ->
            requests += request
            respond(body, status, headers)
        }
        return GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL, "https://api.gbif.org")
    }

    private fun occurrence(key: Long, status: String = "PRESENT", media: String) =
        """{"key":$key,"datasetKey":"50c9509d-22c7-4a22-a47d-8c48425ef4a7","occurrenceStatus":"$status","basisOfRecord":"HUMAN_OBSERVATION",
        "eventDate":"2025-01-01","media":[$media]}"""

    private fun photo(url: String, license: String = "CC BY 4.0") =
        """{"type":"StillImage","identifier":"$url","license":"$license"}"""

    @Test
    fun `GBIF DETECTED is accepted even when the SDK enum does not know it`() = runBlocking {
        val detected = occurrence(42, "DETECTED", photo("https://e.test/detected.jpg"))
        val absent = occurrence(43, "ABSENT", photo("https://e.test/absent.jpg"))
        val body = """{"endOfRecords":true,"results":[$detected,$absent]}"""
        val page = adapter(body = body).fetchEnrichmentPage("SP", 100, 0).getOrNull()!!
        assertThat(page.observations.map { it.gbifRef.gbifId }).isEqualTo(listOf(42L))
    }

    @Test
    fun `raw statuses, including ones the SDK does not know, and each rejection reason are counted`() = runBlocking {
        val rows = listOf(
            occurrence(1, "DETECTED", photo("https://e.test/1.jpg")),
            occurrence(2, "PRESENT", photo("https://e.test/2.jpg")),
            occurrence(3, "ABSENT", photo("https://e.test/3.jpg")),
            occurrence(4, "SIGHTED", photo("https://e.test/4.jpg")),
            occurrence(5, "PRESENT", photo("https://e.test/5.jpg", license = "CC BY-ND 4.0")),
        )
        val page = adapter(body = """{"endOfRecords":true,"results":[${rows.joinToString(",")}]}""")
            .fetchEnrichmentPage("SP", 100, 0).getOrNull()!!
        assertThat(page.rawStatuses).isEqualTo(mapOf("DETECTED" to 1, "PRESENT" to 2, "ABSENT" to 1, "SIGHTED" to 1))
        assertThat(page.rejects).isEqualTo(mapOf("OCCURRENCE_STATUS" to 2, "NO_REUSABLE_MEDIA" to 1))
    }

    @Test
    fun `the request is single species, in the Catalogue of Life, without a dataset and with the three licences`() = runBlocking {
        adapter(body = """{"endOfRecords":true,"results":[]}""").fetchEnrichmentPage("3W7ZK", 100, 200)
        val parameters = requests.single().url.parameters
        assertThat(parameters.getAll("taxonKey")).isEqualTo(listOf("3W7ZK"))
        assertThat(parameters["checklistKey"]).isEqualTo(COL)
        assertThat(parameters["mediaType"]).isEqualTo("StillImage")
        assertThat(parameters["occurrenceStatus"]).isEqualTo("PRESENT")
        assertThat(parameters["basisOfRecord"]).isEqualTo("HUMAN_OBSERVATION")
        assertThat(parameters.contains("datasetKey")).isFalse()
        assertThat(parameters.getAll("license")).isEqualTo(listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"))
        assertThat(parameters["limit"]).isEqualTo("100")
        assertThat(parameters["offset"]).isEqualTo("200")
    }

    @Test
    fun `a page whose records are all filtered out still reports its raw size and is not the end`() = runBlocking {
        val body = """{"endOfRecords":false,"results":[${occurrence(1, "ABSENT", photo("https://e.test/1.jpg"))},
            ${occurrence(2, media = """{"type":"Sound","identifier":"https://e.test/2.mp3"}""")}]}"""
        val page = adapter(body = body).fetchEnrichmentPage("SP", 100, 0).getOrNull()!!
        assertThat(page.observations.size).isEqualTo(0)
        assertThat(page.rawSize).isEqualTo(2)
        assertThat(page.endOfRecords).isFalse()
    }

    @Test
    fun `an accepted photograph keeps its explicit licence and an invalid document is not an empty page`() = runBlocking {
        val page = adapter(body = """{"endOfRecords":true,"results":[${occurrence(5, media = photo("https://e.test/5.jpg"))}]}""")
            .fetchEnrichmentPage("SP", 100, 0).getOrNull()!!
        assertThat(page.observations.single().gbifRef.gbifId).isEqualTo(5L)
        assertThat(page.endOfRecords).isTrue()
        val invalid = adapter(body = """{"results":[]}""").fetchEnrichmentPage("SP", 100, 0)
        assertThat(invalid.leftOrNull()!!.problem).isEqualTo(DownloadProblem.UNAVAILABLE)
    }

    @Test
    fun `an occurrence with a reusable licence does not make its ND photo reusable`() = runBlocking {
        val media = listOf(
            photo("https://e.test/restricted.jpg", "https://creativecommons.org/licenses/by-nc-nd/4.0/"),
            photo("https://e.test/accepted.jpg", "CC BY-SA 4.0"),
        ).joinToString(",")
        val body = """{"endOfRecords":true,"results":[${occurrence(6, media = media).replace("\"media\":", "\"license\":\"CC_BY_4_0\",\"media\":")}]}"""
        val record = adapter(body = body).fetchEnrichmentPage("SP", 100, 0).getOrNull()!!.observations.single()
        assertThat(record.reusableImages().map { it.url.value }).isEqualTo(listOf("https://e.test/accepted.jpg"))
    }

    @Test
    fun `unknown declared rights on a duplicate URL do not allow rapid fill to use the other copy`() = runBlocking {
        val url = "https://e.test/conflict.jpg"
        val media = photo(url, "CC BY 4.0") + "," + photo(url, "permission not specified")
        val body = """{"endOfRecords":true,"results":[${occurrence(7, media = media)}]}"""
        val records = adapter(body = body).fetchEnrichmentPage("SP", 100, 0).getOrNull()!!.observations
        assertThat(records.flatMap { it.reusableImages() }).isEqualTo(emptyList())
    }

    @Test
    fun `a photograph with neither licence nor author is refused and any one of them keeps it`() = runBlocking {
        fun bare(url: String, extra: String = "") = """{"type":"StillImage","identifier":"$url"$extra}"""
        val licensed = "\"license\":\"CC_BY_4_0\","
        val rows = listOf(
            occurrence(71, media = bare("https://e.test/none.jpg")),
            occurrence(72, media = bare("https://e.test/blank.jpg", ",\"rightsHolder\":\"  \",\"creator\":\" \"")),
            occurrence(73, media = bare("https://e.test/creator.jpg", ",\"creator\":\"Ann\"")),
            occurrence(74, media = bare("https://e.test/holder.jpg", ",\"rightsHolder\":\"Bob\",\"creator\":\"\"")),
            occurrence(75, media = photo("https://e.test/licence-only.jpg")),
            occurrence(76, media = bare("https://e.test/none-2.jpg") + "," + photo("https://e.test/other.jpg", "CC BY 4.0")),
        ).map { it.replace("\"media\":", licensed + "\"media\":") }
        val page = adapter(body = """{"endOfRecords":true,"results":[${rows.joinToString(",")}]}""")
            .fetchEnrichmentPage("SP", 100, 0).getOrNull()!!
        assertThat(page.rejects).isEqualTo(mapOf("NO_REUSABLE_MEDIA" to 2))
        val kept = page.observations.associate { record ->
            record.gbifRef.gbifId to record.media.map { "${it.license.type}:${it.license.rightsHolder}:${it.url.value.substringAfterLast('/')}" }
        }
        assertThat(kept).isEqualTo(mapOf(
            73L to listOf("CC_BY:Ann:creator.jpg"),
            74L to listOf("CC_BY:Bob:holder.jpg"),
            75L to listOf("CC_BY:null:licence-only.jpg"),
            76L to listOf("CC_BY:null:other.jpg"),
        ))
    }

    @Test
    fun `429 reports its delay and a single request is made`() = runBlocking {
        val failure = adapter(HttpStatusCode.TooManyRequests, Headers.build { append(HttpHeaders.RetryAfter, "30") }, "").fetchEnrichmentPage("SP", 100, 0)
        assertThat(failure.leftOrNull()!!.problem).isEqualTo(DownloadProblem.QUOTA)
        assertThat(failure.leftOrNull()!!.retryAfter).isEqualTo(Duration.ofSeconds(30))
        assertThat(requests.size).isEqualTo(1)
    }
}
