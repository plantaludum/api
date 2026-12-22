package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.observation.application.mappers.toDtoOut
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesPort
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesQuery
import org.plantaludum.base.observation.application.port.`in`.MAX_RANDOM_IMAGES
import org.plantaludum.base.observation.application.port.`in`.RandomImagesRetrievedEvent
import org.plantaludum.base.observation.application.service.RandomPhotoPool
import org.plantaludum.common.application.error.ApplicationError

internal class GetRandomImagesUseCase(
    private val randomPhotoPool: RandomPhotoPool,
) : GetRandomImagesPort {

    override suspend fun getRandomImages(query: GetRandomImagesQuery): Either<ApplicationError, RandomImagesRetrievedEvent> = either {
        ensure(query.limit in 1..MAX_RANDOM_IMAGES) {
            ApplicationError.Validation(message = "limit must be between 1 and $MAX_RANDOM_IMAGES, got ${query.limit}")
        }
        val photos = randomPhotoPool.draw(query.limit).mapLeft { it.toApplicationError() }.bind()
        RandomImagesRetrievedEvent(photos.map { it.image.toDtoOut() })
    }
}
