package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.left
import arrow.core.right
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.GbifDatasetReadError
import org.plantaludum.base.observation.application.port.out.GbifDatasetRecord
import org.plantaludum.gbif.sdk.GbifClient
import java.io.IOException

private const val DATASET = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"
private const val ORGANIZATION = "28eb1a3f-1c15-4a95-931a-4af90ecb574d"

/** The stubbed bodies keep the shape of the GBIF registry responses, with fields the adapter ignores. */
class GbifDatasetRegistryAdapterTest {

    private val requestedPaths = mutableListOf<String>()

    private fun adapter(handler: MockRequestHandleScope.(path: String) -> HttpResponseData): GbifDatasetRegistryAdapter {
        val engine = MockEngine { request ->
            requestedPaths += request.url.encodedPath
            handler(request.url.encodedPath)
        }
        return GbifDatasetRegistryAdapter(GbifClient(engine = engine))
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, Headers.build { append(HttpHeaders.ContentType, "application/json") })

    private val datasetBody = """
        {
          "key": "$DATASET",
          "installationKey": "997448a8-f762-11e1-a439-00145eb45e9a",
          "publishingOrganizationKey": "$ORGANIZATION",
          "doi": "10.15468/ab3s5x",
          "version": "2026.12",
          "external": false,
          "numConstituents": 0,
          "type": "OCCURRENCE",
          "title": "iNaturalist Research-grade Observations",
          "language": "eng",
          "license": "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
          "citation": {
            "text": "iNaturalist contributors, iNaturalist (2026). iNaturalist Research-grade Observations. iNaturalist.org. Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25.",
            "citationProvidedBySource": false
          },
          "contacts": [{"key": 1, "type": "ORIGINATOR", "primary": true}]
        }
    """.trimIndent()

    @Test
    fun `a dataset is read with its title, DOI, licence address, citation text and organization key`(): Unit = runBlocking {
        val adapter = adapter { json(datasetBody) }

        adapter.readDataset(DATASET) shouldBe GbifDatasetRecord(
            title = "iNaturalist Research-grade Observations",
            doi = "10.15468/ab3s5x",
            license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
            citation = "iNaturalist contributors, iNaturalist (2026). iNaturalist Research-grade Observations. iNaturalist.org. " +
                "Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25.",
            publishingOrganizationKey = ORGANIZATION,
        ).right()
        requestedPaths shouldContainExactly listOf("/v1/dataset/$DATASET")
    }

    @Test
    fun `the publisher name is the title of the organization`(): Unit = runBlocking {
        val adapter = adapter { json("""{"key": "$ORGANIZATION", "title": "iNaturalist.org", "country": "US", "endorsementApproved": true}""") }

        adapter.readPublisherName(ORGANIZATION) shouldBe "iNaturalist.org".right()
        requestedPaths shouldContainExactly listOf("/v1/organization/$ORGANIZATION")
    }

    @Test
    fun `a dataset without a DOI, a licence or a citation is read with these fields missing`(): Unit = runBlocking {
        val adapter = adapter { json("""{"key": "$DATASET", "title": "Flora of somewhere", "publishingOrganizationKey": "$ORGANIZATION", "doi": null, "citation": {}}""") }

        adapter.readDataset(DATASET) shouldBe GbifDatasetRecord(
            title = "Flora of somewhere", doi = null, license = null, citation = null, publishingOrganizationKey = ORGANIZATION,
        ).right()
    }

    @Test
    fun `a failed organization call is an explicit error and leaves the dataset reading untouched`(): Unit = runBlocking {
        val adapter = adapter { path -> if (path.contains("/organization/")) json("{}", HttpStatusCode.ServiceUnavailable) else json(datasetBody) }

        adapter.readDataset(DATASET).isRight() shouldBe true
        adapter.readPublisherName(ORGANIZATION) shouldBe GbifDatasetReadError.Unavailable(503).left()
    }

    @Test
    fun `a GBIF error status, an unknown key, an unreadable body and a network failure are each an explicit error`(): Unit = runBlocking {
        adapter { json("""{"error": "boom"}""", HttpStatusCode.InternalServerError) }.readDataset(DATASET) shouldBe
            GbifDatasetReadError.Unavailable(500).left()
        adapter { json("", HttpStatusCode.NotFound) }.readDataset(DATASET) shouldBe GbifDatasetReadError.NotFound.left()
        adapter { json("<html>maintenance</html>") }.readDataset(DATASET) shouldBe GbifDatasetReadError.Unreadable.left()
        adapter { json("[]") }.readDataset(DATASET) shouldBe GbifDatasetReadError.Unreadable.left()
        adapter { throw IOException("connection refused") }.readDataset(DATASET) shouldBe GbifDatasetReadError.Unavailable().left()
    }
}
