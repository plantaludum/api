package org.plantaludum.base.observation.adapter.`in`.web.api.v1

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesPort
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesQuery
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsPort
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.RandomImagesRetrievedEvent
import org.plantaludum.common.application.error.ApplicationError
import org.springframework.web.bind.annotation.RequestParam
import java.lang.reflect.Proxy

class RandomImagesControllerTest {

    private class RecordingRandomImages : GetRandomImagesPort {
        var lastQuery: GetRandomImagesQuery? = null

        override suspend fun getRandomImages(query: GetRandomImagesQuery): Either<ApplicationError, RandomImagesRetrievedEvent> {
            lastQuery = query
            if (query.limit !in 1..20) return Either.Left(ApplicationError.Validation(message = "limit"))
            return RandomImagesRetrievedEvent(List(query.limit) { image(it) }).right()
        }

        fun image(index: Int) = MediaDtoOut(
            url = "https://example.org/$index.jpg", type = "STILL_IMAGE", attributionText = "Jane Doe — CC_BY",
            licenseType = "CC_BY", allowsReuse = true,
        )
    }

    private val randomImages = RecordingRandomImages()

    // The other ports are not reached by this route.
    private val controller = ObservationController(
        observationApi = unused(),
        getTaxaPreviewsPort = unused(),
        getRandomImagesPort = randomImages,
        getPhotoSourcesPort = unused(),
        getTaxonPhotosPort = unused(),
    )

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> error("not used") } as T

    @Test
    fun `a limit out of range answers 400 with the validation error`() {
        runBlocking {
            listOf(0, 21).forEach { limit ->
                val response = controller.getRandomImages(limit)

                assertThat(response.statusCode.value()).isEqualTo(400)
                assertThat((response.body as ApplicationError).code).isEqualTo("VALIDATION_ERROR")
            }
        }
    }

    @Test
    fun `the photos are returned as a plain list`() {
        runBlocking {
            val response = controller.getRandomImages(3)

            assertThat(response.statusCode.value()).isEqualTo(200)
            assertThat(response.body).isEqualTo(List(3) { randomImages.image(it) })
        }
    }

    @Test
    fun `the default limit is 8`() {
        val limit = ObservationController::class.java.methods.single { it.name == "getRandomImages" }.parameters.first()

        assertThat(limit.getAnnotation(RequestParam::class.java)?.defaultValue).isEqualTo("8")
        runBlocking { controller.getRandomImages(8) }
        assertThat(randomImages.lastQuery).isEqualTo(GetRandomImagesQuery())
    }
}
