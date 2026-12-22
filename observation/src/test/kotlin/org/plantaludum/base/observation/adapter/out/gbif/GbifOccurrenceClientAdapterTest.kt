package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.gbif.sdk.GbifClient
import java.time.LocalTime

private const val COL = "7ddf754f-d193-4cc9-b351-99906754a03b"

class GbifOccurrenceClientAdapterTest {

  private fun adapterWithResponse(body: String, status: HttpStatusCode = HttpStatusCode.OK): GbifOccurrenceClientAdapter {
    val engine = MockEngine { _ ->
      respond(
        content = body,
        status = status,
        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
      )
    }
    return GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL)
  }

  @Test
  fun `maps a PRESENT occurrence with still-image media into an observation`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 987654321,
            "datasetKey": "abc-dataset",
            "eventDate": "2024-05-01",
            "decimalLatitude": 48.85,
            "decimalLongitude": 2.35,
            "country": "France",
            "countryCode": "FR",
            "recordedBy": "jdoe",
            "identifiedBy": "asmith",
            "occurrenceStatus": "PRESENT",
            "license": "CC_BY_4_0",
            "media": [
              {
                "type": "StillImage",
                "identifier": "https://example.org/photo.jpg",
                "rightsHolder": "asmith"
              }
            ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      assertThat(result.isRight()).isTrue()
      val observations = (result as Either.Right).value
      assertThat(observations).hasSize(1)

      val observation = observations.first()
      assertThat(observation.taxonId.value).isEqualTo("42")
      assertThat(observation.gbifRef.gbifId).isEqualTo(987654321L)
      assertThat(observation.media).hasSize(1)
      assertThat(observation.media.first().type).isEqualTo(MediaType.STILL_IMAGE)
      assertThat(observation.media.first().license.type).isEqualTo(LicenseType.CC_BY)
    }
  }

  @Test
  fun `derives each media licence from its own verbatim url, not the occurrence licence`() {
    // Real GBIF returns licences as CC URLs; the occurrence-level licence here is UNSPECIFIED, so a
    // correct result must come from each media item's own `license` string.
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 1,
            "eventDate": "2024-05-01",
            "occurrenceStatus": "PRESENT",
            "license": "UNSPECIFIED",
            "media": [
              { "type": "StillImage", "identifier": "https://example.org/a.jpg", "license": "http://creativecommons.org/licenses/by-nc/4.0/" },
              { "type": "StillImage", "identifier": "https://example.org/b.jpg", "license": "http://creativecommons.org/publicdomain/zero/1.0/" },
              { "type": "StillImage", "identifier": "https://example.org/c.jpg", "license": "Copyright" }
            ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      assertThat(result.isRight()).isTrue()
      val media = (result as Either.Right).value.first().media
      assertThat(media.map { it.license.type }).isEqualTo(
        listOf(LicenseType.CC_BY_NC, LicenseType.CC0, LicenseType.ALL_RIGHTS_RESERVED),
      )
    }
  }

  @Test
  fun `falls back to the occurrence licence when a media item declares none`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 1,
            "eventDate": "2024-05-01",
            "occurrenceStatus": "PRESENT",
            "license": "CC_BY_4_0",
            "media": [ { "type": "StillImage", "identifier": "https://example.org/a.jpg" } ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      val media = (result as Either.Right).value.first().media.first()
      assertThat(media.license.type).isEqualTo(LicenseType.CC_BY)
    }
  }

  @Test
  fun `refuses a photo without a licence in an occurrence without a licence`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 1,
            "eventDate": "2024-05-01",
            "occurrenceStatus": "PRESENT",
            "license": "UNSPECIFIED",
            "media": [ { "type": "StillImage", "identifier": "https://example.org/a.jpg", "rightsHolder": "Ed Dolphin" } ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val observations = (adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10) as Either.Right).value

      assertThat(observations.none { it.hasUsableMedia() }).isTrue()
    }
  }

  @Test
  fun `drops ABSENT occurrences`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 1,
            "eventDate": "2024-05-01",
            "occurrenceStatus": "ABSENT",
            "media": [ { "type": "StillImage", "identifier": "https://example.org/a.jpg" } ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).hasSize(0)
    }
  }

  @Test
  fun `drops occurrences left with no usable media`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          { "key": 1, "eventDate": "2024-05-01", "occurrenceStatus": "PRESENT", "media": [] }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).hasSize(0)
    }
  }

  @Test
  fun `normalises textual licence labels, not only creative commons urls`() {
    val body = """
      {
        "count": 1,
        "endOfRecords": true,
        "results": [
          {
            "key": 1,
            "eventDate": "2024-05-01",
            "occurrenceStatus": "PRESENT",
            "license": "UNSPECIFIED",
            "media": [
              { "type": "StillImage", "identifier": "https://example.org/a.jpg", "license": "CC BY-NC 4.0" },
              { "type": "StillImage", "identifier": "https://example.org/b.jpg", "license": "CC0 1.0" },
              { "type": "StillImage", "identifier": "https://example.org/c.jpg", "license": "CC_BY_4_0" },
              { "type": "StillImage", "identifier": "https://example.org/d.jpg", "license": "https://creativecommons.org/licenses/by-sa/4.0/deed.fr" },
              { "type": "StillImage", "identifier": "https://example.org/e.jpg", "license": "All rights reserved" }
            ]
          }
        ]
      }
    """.trimIndent()

    runBlocking {
      val result = adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10)

      val media = (result as Either.Right).value.first().media
      assertThat(media.map { it.license.type }).isEqualTo(
        listOf(
          LicenseType.CC_BY_NC,
          LicenseType.CC0,
          LicenseType.CC_BY,
          LicenseType.CC_BY_SA,
          LicenseType.ALL_RIGHTS_RESERVED,
        ),
      )
    }
  }

  @Test
  fun `forwards the pagination offset to GBIF`() {
    var capturedUrl: io.ktor.http.Url? = null
    val engine = MockEngine { request ->
      capturedUrl = request.url
      respond(
        content = """{"count":0,"endOfRecords":true,"results":[]}""",
        status = HttpStatusCode.OK,
        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
      )
    }

    runBlocking {
      GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL)
        .fetchObservations(taxonId = "42", limit = 10, offset = 20)
    }

    assertThat(capturedUrl!!.parameters["offset"]).isEqualTo("20")
  }

  @Test
  fun `restricts the GBIF query to reuse-permitting licenses`() {    var capturedUrl: io.ktor.http.Url? = null
    val engine = MockEngine { request ->
      capturedUrl = request.url
      respond(
        content = """{"count":0,"endOfRecords":true,"results":[]}""",
        status = HttpStatusCode.OK,
        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
      )
    }

    runBlocking {
      GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL).fetchObservations(taxonId = "42", limit = 10)
    }

    assertThat(capturedUrl!!.parameters.getAll("license"))
      .isEqualTo(listOf("CC0_1_0", "CC_BY_4_0", "CC_BY_NC_4_0"))
  }

  @Test
  fun `fails when GBIF returns a non-2xx response`() {
    runBlocking {
      val result = adapterWithResponse("""{"message":"boom"}""", status = HttpStatusCode.InternalServerError)
        .fetchObservations(taxonId = "42", limit = 10)

      assertThat(result.isLeft()).isTrue()
    }
  }

  // Real records saved from GBIF on 2026-12-09 (also used by the GBIF SDK contract test).
  private fun fixture(name: String): String =
    requireNotNull(javaClass.getResource("/gbif/$name")) { "missing fixture $name" }.readText()

  private fun searchResponse(vararg occurrences: String): String =
    """{"count": ${occurrences.size}, "endOfRecords": true, "results": [${occurrences.joinToString(",")}]}"""

  private fun single(body: String) = runBlocking {
    (adapterWithResponse(body).fetchObservations(taxonId = "42", limit = 10) as Either.Right).value.single()
  }

  @Test
  fun `maps the occurrence detail of a real iNaturalist record`() {
    val observation = single(searchResponse(fixture("inaturalist-5153030374.json")))

    assertThat(observation.eventTime).isEqualTo(LocalTime.of(10, 59, 13))
    assertThat(observation.location.locality).isEqualTo("Marroquina, 28030 Madrid, España")
    assertThat(observation.location.countryCode).isEqualTo("ES")
    assertThat(observation.gbifRef.institutionCode).isEqualTo("iNaturalist")
    assertThat(observation.gbifRef.sourceUrl).isEqualTo("https://www.inaturalist.org/observations/79620063")
  }

  @Test
  fun `prefers locality, reads an hour without seconds and falls back to the occurrence id`() {
    val observation = single(searchResponse(fixture("observation-org-6150465267.json")))

    assertThat(observation.location.locality).isEqualTo("Krimpen aan den IJssel - EZH-bos")
    assertThat(observation.eventTime).isEqualTo(LocalTime.of(14, 35))
    assertThat(observation.gbifRef.institutionCode).isNull()
    assertThat(observation.gbifRef.sourceUrl).isEqualTo("https://observation.org/observation/384231526")
  }

  @Test
  fun `leaves the detail empty for a sparse record, without failing`() {
    val sparse = fixture("sparse.json").replace("\"2021-05-21T10:59:13\"", "\"2021-05-21\"")
    val observation = single(searchResponse(sparse))

    assertThat(observation.eventTime).isNull()
    assertThat(observation.location.locality).isNull()
    assertThat(observation.gbifRef.institutionCode).isNull()
    assertThat(observation.gbifRef.sourceUrl).isNull()
  }

  @Test
  fun `takes the time of eventDate when eventTime is absent, but not a midnight placeholder`() {
    val withTime = single(searchResponse(fixture("sparse.json")))
    assertThat(withTime.eventTime).isEqualTo(LocalTime.of(10, 59, 13))

    val midnight = fixture("sparse.json").replace("\"2021-05-21T10:59:13\"", "\"2021-05-21T00:00:00\"")
    assertThat(single(searchResponse(midnight)).eventTime).isNull()
  }

  @Test
  fun `falls back to stateProvince for the place and keeps only web urls as source`() {
    val record = fixture("inaturalist-5153030374.json")
      .replace("\"verbatimLocality\": \"Marroquina, 28030 Madrid, España\"", "\"verbatimLocality\": \"  \"")
      .replace("\"references\": \"https://www.inaturalist.org/observations/79620063\"", "\"references\": \"urn:catalog:inat:79620063\"")
      .replace("\"occurrenceID\": \"https://www.inaturalist.org/observations/79620063\"", "\"occurrenceID\": \"urn:uuid:1\"")
    val observation = single(searchResponse(record))

    assertThat(observation.location.locality).isEqualTo("Comunidad de Madrid")
    assertThat(observation.gbifRef.sourceUrl).isNull()
  }

  @Test
  fun `sends the Catalogue of Life id as taxonKey together with the checklist key`() {
    runBlocking {
      var query: io.ktor.http.Parameters? = null
      val engine = MockEngine { request ->
        query = request.url.parameters
        respond("""{"count":0,"endOfRecords":true,"results":[]}""", HttpStatusCode.OK, Headers.build { append(HttpHeaders.ContentType, "application/json") })
      }

      GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL).fetchObservations(taxonId = "3W7ZK", limit = 10)

      assertThat(query!!.getAll("taxonKey")).isEqualTo(listOf("3W7ZK"))
      assertThat(query!!["checklistKey"]).isEqualTo(COL)
      assertThat(query!!.getAll("mediaType")).isEqualTo(listOf("StillImage"))
    }
  }

  @Test
  fun `the exact taxon is the accepted usage of the checklist classification, else the requested id`() {
    val body = """
      {"count": 2, "endOfRecords": true, "results": [
        {"key": 1, "eventDate": "2024-05-01", "taxonKey": 3117424, "occurrenceStatus": "PRESENT", "license": "CC_BY_4_0",
         "classifications": {
           "$COL": {"usage": {"key": "OLDSYN"}, "acceptedUsage": {"key": "4QHKG-V"}},
           "d7dddbf4-2cf0-4f39-9b2a-bb099caae36c": {"acceptedUsage": {"key": "3117424"}}
         },
         "media": [{"type": "StillImage", "identifier": "https://example.org/1.jpg"}]},
        {"key": 2, "eventDate": "2024-05-01", "occurrenceStatus": "PRESENT", "license": "CC_BY_4_0",
         "media": [{"type": "StillImage", "identifier": "https://example.org/2.jpg"}]}
      ]}
    """.trimIndent()

    val observations = runBlocking { adapterWithResponse(body).fetchObservations(taxonId = "4QHKG", limit = 10) }.getOrNull()!!

    assertThat(observations.map { it.taxonId.value }).isEqualTo(listOf("4QHKG-V", "4QHKG"))
  }

  @Test
  fun `asks GBIF for human observations only`() {
    var query: io.ktor.http.Parameters? = null
    val engine = MockEngine { request ->
      query = request.url.parameters
      respond("""{"count":0,"endOfRecords":true,"results":[]}""", HttpStatusCode.OK, Headers.build { append(HttpHeaders.ContentType, "application/json") })
    }

    runBlocking { GbifOccurrenceClientAdapter(GbifClient(engine = engine), COL).fetchObservations(taxonId = "42", limit = 10) }

    assertThat(query!!.getAll("basisOfRecord")).isEqualTo(listOf("HUMAN_OBSERVATION"))
  }

  @Test
  fun `drops a preserved specimen even when GBIF returns one`() {
    fun record(key: Int, basisOfRecord: String) =
      """{"key": $key, "eventDate": "2024-05-01", "occurrenceStatus": "PRESENT", "license": "CC_BY_4_0",
         "basisOfRecord": "$basisOfRecord",
         "media": [{"type": "StillImage", "identifier": "https://example.org/$key.jpg"}]}"""
    val body = searchResponse(record(1, "PRESERVED_SPECIMEN"), record(2, "HUMAN_OBSERVATION"))

    assertThat(single(body).gbifRef.gbifId).isEqualTo(2L)
  }
}
