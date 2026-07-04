package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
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

class GbifOccurrenceClientAdapterTest {

  private fun adapterWithResponse(body: String, status: HttpStatusCode = HttpStatusCode.OK): GbifOccurrenceClientAdapter {
    val engine = MockEngine { _ ->
      respond(
        content = body,
        status = status,
        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
      )
    }
    return GbifOccurrenceClientAdapter(GbifClient(engine = engine))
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
      val result = adapterWithResponse(body).fetchObservations(taxonId = 42L, limit = 10)

      assertThat(result.isRight()).isTrue()
      val observations = (result as Either.Right).value
      assertThat(observations).hasSize(1)

      val observation = observations.first()
      assertThat(observation.taxonId.value).isEqualTo(42L)
      assertThat(observation.gbifRef.gbifId).isEqualTo(987654321L)
      assertThat(observation.media).hasSize(1)
      assertThat(observation.media.first().type).isEqualTo(MediaType.STILL_IMAGE)
      assertThat(observation.media.first().license.type).isEqualTo(LicenseType.CC_BY)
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
      val result = adapterWithResponse(body).fetchObservations(taxonId = 42L, limit = 10)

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
      val result = adapterWithResponse(body).fetchObservations(taxonId = 42L, limit = 10)

      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).hasSize(0)
    }
  }

  @Test
  fun `fails when GBIF returns a non-2xx response`() {
    runBlocking {
      val result = adapterWithResponse("""{"message":"boom"}""", status = HttpStatusCode.InternalServerError)
        .fetchObservations(taxonId = 42L, limit = 10)

      assertThat(result.isLeft()).isTrue()
    }
  }
}
