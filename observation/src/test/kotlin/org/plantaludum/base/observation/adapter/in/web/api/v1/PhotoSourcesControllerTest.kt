package org.plantaludum.base.observation.adapter.`in`.web.api.v1

import arrow.core.Either
import arrow.core.right
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesPort
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesQuery
import org.plantaludum.base.observation.application.port.`in`.PhotoSourceDtoOut
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcePageDtoOut
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcesRetrievedEvent
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.springframework.web.bind.annotation.RequestParam
import java.lang.reflect.Proxy

class PhotoSourcesControllerTest {

    private class RecordingPhotoSources : GetPhotoSourcesPort {
        var lastQuery: GetPhotoSourcesQuery? = null
        var failure: ApplicationError? = null

        val page = PhotoSourcePageDtoOut(
            items = listOf(
                PhotoSourceDtoOut(
                    datasetKey = "50c9509d-22c7-4a22-a47d-8c48425ef4a7", title = "iNaturalist Research-grade Observations",
                    publisher = "iNaturalist.org", doi = "10.15468/ab3s5x", licenseType = "CC_BY_NC", citation = "Citation",
                    url = "https://doi.org/10.15468/ab3s5x",
                ),
            ),
            page = 0, size = 20, totalElements = 1, totalPages = 1,
        )

        override suspend fun getPhotoSources(query: GetPhotoSourcesQuery): Either<ApplicationError, PhotoSourcesRetrievedEvent> {
            lastQuery = query
            failure?.let { return Either.Left(it) }
            return PhotoSourcesRetrievedEvent(page).right()
        }
    }

    private val photoSources = RecordingPhotoSources()

    // The other ports are not reached by this route.
    private val controller = ObservationController(
        observationApi = unused(),
        getTaxaPreviewsPort = unused(),
        getRandomImagesPort = unused(),
        getPhotoSourcesPort = photoSources,
        getTaxonPhotosPort = unused(),
    )

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> error("not used") } as T

    @Test
    fun `the sources are returned as a page`() {
        val response = runBlocking { controller.getPhotoSources(page = 0, size = 20) }

        response.statusCode.value() shouldBe 200
        response.body shouldBe photoSources.page
    }

    @Test
    fun `the page and the size default to 0 and 20, and are passed as received`() {
        val parameters = ObservationController::class.java.methods.single { it.name == "getPhotoSources" }.parameters

        parameters.take(2).map { it.getAnnotation(RequestParam::class.java)?.defaultValue } shouldBe listOf("0", "20")
        runBlocking { controller.getPhotoSources(page = 0, size = 20) }
        photoSources.lastQuery shouldBe GetPhotoSourcesQuery()
        runBlocking { controller.getPhotoSources(page = -1, size = 500) }
        photoSources.lastQuery shouldBe GetPhotoSourcesQuery(PageQuery(page = -1, size = 500))
        photoSources.lastQuery!!.page.run { safePage to safeSize } shouldBe (0 to 100)
    }

    @Test
    fun `a failure of the storage answers 500`() {
        photoSources.failure = ApplicationError.Unexpected(message = "database down")

        val response = runBlocking { controller.getPhotoSources(page = 0, size = 20) }

        response.statusCode.value() shouldBe 500
    }
}
