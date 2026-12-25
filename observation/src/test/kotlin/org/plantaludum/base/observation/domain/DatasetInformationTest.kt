package org.plantaludum.base.observation.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DatasetInformationTest {

    private val key = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"

    @Test
    fun `a full dataset keeps its fields, reads its licence as a photo licence code and points to its DOI address`() {
        val dataset = DatasetInformation.of(
            datasetKey = key,
            title = " iNaturalist Research-grade Observations ",
            doi = "10.15468/ab3s5x",
            publisherName = "iNaturalist.org",
            license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
            citation = "iNaturalist contributors (2026). Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25.",
        )

        dataset.title shouldBe "iNaturalist Research-grade Observations"
        dataset.publisherName shouldBe "iNaturalist.org"
        dataset.licenseType shouldBe LicenseType.CC_BY_NC
        dataset.sourceUrl shouldBe "https://doi.org/10.15468/ab3s5x"
        dataset.citation shouldBe
            "iNaturalist contributors (2026). Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25."
    }

    @Test
    fun `a dataset without a DOI points to its GBIF page`() {
        val dataset = DatasetInformation.of(datasetKey = key, title = "Flora", doi = "  ")

        dataset.doi.shouldBeNull()
        dataset.sourceUrl shouldBe "https://www.gbif.org/dataset/$key"
    }

    @Test
    fun `a DOI written as an address or with a prefix is kept as the bare DOI`() {
        listOf("https://doi.org/10.15468/ab3s5x", "http://dx.doi.org/10.15468/ab3s5x", "doi:10.15468/ab3s5x").forEach { written ->
            val dataset = DatasetInformation.of(datasetKey = key, doi = written)

            dataset.doi shouldBe "10.15468/ab3s5x"
            dataset.sourceUrl shouldBe "https://doi.org/10.15468/ab3s5x"
        }
    }

    @Test
    fun `each licence under which a photo can be served is read as its code`() {
        mapOf(
            "http://creativecommons.org/publicdomain/zero/1.0/legalcode" to LicenseType.CC0,
            "http://creativecommons.org/licenses/by/4.0/legalcode" to LicenseType.CC_BY,
            "http://creativecommons.org/licenses/by-nc/4.0/legalcode" to LicenseType.CC_BY_NC,
            "https://creativecommons.org/licenses/by-sa/4.0/" to LicenseType.CC_BY_SA,
            "https://creativecommons.org/licenses/by-nc-sa/4.0/" to LicenseType.CC_BY_NC_SA,
        ).forEach { (text, code) ->
            DatasetInformation.of(datasetKey = key, license = text).licenseType shouldBe code
        }
    }

    @Test
    fun `an unrecognized licence, or one that forbids serving a photo, gives no licence code and keeps its text`() {
        listOf("UNSPECIFIED", "unsupported", "https://creativecommons.org/licenses/by-nd/4.0/", "All rights reserved").forEach { text ->
            val dataset = DatasetInformation.of(datasetKey = key, title = "Flora", license = text)

            dataset.licenseType.shouldBeNull()
            dataset.license shouldBe text
        }
    }

    @Test
    fun `a dataset never read has its key and its GBIF page only`() {
        val dataset = DatasetInformation.neverRead(key)

        dataset.datasetKey shouldBe key
        dataset.sourceUrl shouldBe "https://www.gbif.org/dataset/$key"
        listOf(dataset.title, dataset.doi, dataset.publisherName, dataset.license, dataset.citation).forEach { it.shouldBeNull() }
        dataset.licenseType.shouldBeNull()
    }
}
