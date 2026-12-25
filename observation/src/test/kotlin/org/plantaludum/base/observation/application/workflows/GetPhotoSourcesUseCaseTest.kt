package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesQuery
import org.plantaludum.base.observation.application.port.`in`.PhotoSourceDtoOut
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcePageDtoOut
import org.plantaludum.base.observation.application.port.out.FindPhotoSourcesPort
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

class GetPhotoSourcesUseCaseTest {

    private class FakeSources(private val stored: List<DatasetInformation>) : FindPhotoSourcesPort {
        var failure: WorkflowError? = null
        var lastPage: PageQuery? = null

        override suspend fun findPhotoSources(page: PageQuery): Either<WorkflowError, PagedResult<DatasetInformation>> {
            lastPage = page
            failure?.let { return it.left() }
            return PagedResult.of(stored.drop(page.offset.toInt()).take(page.safeSize), page, stored.size.toLong()).right()
        }
    }

    private val inaturalist = DatasetInformation.of(
        datasetKey = "50c9509d-22c7-4a22-a47d-8c48425ef4a7",
        title = "iNaturalist Research-grade Observations",
        doi = "10.15468/ab3s5x",
        publisherName = "iNaturalist.org",
        license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
        citation = "iNaturalist contributors (2026). Accessed via GBIF.org on 2026-12-25.",
    )

    private fun sources(port: FakeSources, page: PageQuery = PageQuery()): PhotoSourcePageDtoOut =
        runBlocking { (GetPhotoSourcesUseCase(port).getPhotoSources(GetPhotoSourcesQuery(page)) as Either.Right).value.sources }

    @Test
    fun `a source with its information carries its key, title, publisher, DOI, licence code, citation and DOI address`() {
        sources(FakeSources(listOf(inaturalist))).items shouldContainExactly listOf(
            PhotoSourceDtoOut(
                datasetKey = "50c9509d-22c7-4a22-a47d-8c48425ef4a7",
                title = "iNaturalist Research-grade Observations",
                publisher = "iNaturalist.org",
                doi = "10.15468/ab3s5x",
                licenseType = "CC_BY_NC",
                citation = "iNaturalist contributors (2026). Accessed via GBIF.org on 2026-12-25.",
                url = "https://doi.org/10.15468/ab3s5x",
            ),
        )
    }

    @Test
    fun `a source without a DOI points to its GBIF page, and an unrecognized licence gives no licence code`() {
        val withoutDoi = DatasetInformation.of(datasetKey = "no-doi", title = "Flora", publisherName = "Herbarium", license = "UNSPECIFIED")

        sources(FakeSources(listOf(withoutDoi))).items shouldContainExactly listOf(
            PhotoSourceDtoOut(
                datasetKey = "no-doi", title = "Flora", publisher = "Herbarium", doi = null, licenseType = null, citation = null,
                url = "https://www.gbif.org/dataset/no-doi",
            ),
        )
    }

    @Test
    fun `a dataset never read is returned with its key and its GBIF page, next to a dataset with its information`() {
        val page = sources(FakeSources(listOf(inaturalist, DatasetInformation.neverRead("never-read"))))

        page.items.map { it.datasetKey } shouldContainExactly listOf("50c9509d-22c7-4a22-a47d-8c48425ef4a7", "never-read")
        page.items.last() shouldBe PhotoSourceDtoOut(
            datasetKey = "never-read", title = null, publisher = null, doi = null, licenseType = null, citation = null,
            url = "https://www.gbif.org/dataset/never-read",
        )
    }

    @Test
    fun `the page carries the page, the size, the total and the number of pages`() {
        val stored = List(45) { DatasetInformation.of(datasetKey = "k-$it", title = "Title $it") }
        val port = FakeSources(stored)

        val first = sources(port)
        val third = sources(port, PageQuery(page = 2, size = 20))

        first.items.size shouldBe 20
        first.run { listOf(page, size, totalElements.toInt(), totalPages) } shouldContainExactly listOf(0, 20, 45, 3)
        third.items.size shouldBe 5
        third.page shouldBe 2
    }

    @Test
    fun `a size of 500 is brought back to 100, a negative page to 0, and a page after the last one is empty with the real total`() {
        val port = FakeSources(List(120) { DatasetInformation.of(datasetKey = "k-$it") })

        val clamped = sources(port, PageQuery(page = -3, size = 500))
        val after = sources(port, PageQuery(page = 9, size = 100))

        clamped.items.size shouldBe 100
        clamped.size shouldBe 100
        clamped.page shouldBe 0
        after.items.shouldBeEmpty()
        after.totalElements shouldBe 120
        after.totalPages shouldBe 2
    }

    @Test
    fun `no source gives an empty page with a total of 0`() {
        val page = sources(FakeSources(emptyList()))

        page.items.shouldBeEmpty()
        page.totalElements shouldBe 0
        page.totalPages shouldBe 0
    }

    @Test
    fun `a storage failure is an unexpected error`() {
        val port = FakeSources(emptyList()).apply { failure = ServerError("database down") }

        val result = runBlocking { GetPhotoSourcesUseCase(port).getPhotoSources(GetPhotoSourcesQuery()) }

        (result as Either.Left).value.code shouldBe ApplicationError.Unexpected(message = "x").code
    }
}
