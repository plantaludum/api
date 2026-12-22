package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

internal const val DEFAULT_RANDOM_IMAGES = 8
internal const val MAX_RANDOM_IMAGES = 20

/** [limit] as received: the use case refuses a value outside 1 to [MAX_RANDOM_IMAGES]. */
internal data class GetRandomImagesQuery(val limit: Int = DEFAULT_RANDOM_IMAGES) : Query

internal data class RandomImagesRetrievedEvent(val images: List<MediaDtoOut>) : AppEvent()

/**
 * Random displayable photos of the stored observations, one per species.
 * It reads the stored photos only: it never calls GBIF and never queues a fetch.
 */
internal interface GetRandomImagesPort {
    suspend fun getRandomImages(query: GetRandomImagesQuery): Either<ApplicationError, RandomImagesRetrievedEvent>
}
