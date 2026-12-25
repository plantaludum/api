package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.mappers.toDtoOut
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesPort
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesQuery
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcePageDtoOut
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcesRetrievedEvent
import org.plantaludum.base.observation.application.port.out.FindPhotoSourcesPort
import org.plantaludum.common.application.error.ApplicationError

internal class GetPhotoSourcesUseCase(
    private val findPhotoSourcesPort: FindPhotoSourcesPort,
) : GetPhotoSourcesPort {

    override suspend fun getPhotoSources(query: GetPhotoSourcesQuery): Either<ApplicationError, PhotoSourcesRetrievedEvent> = either {
        val page = findPhotoSourcesPort.findPhotoSources(query.page).mapLeft { it.toApplicationError() }.bind()
        PhotoSourcesRetrievedEvent(
            PhotoSourcePageDtoOut(
                items = page.items.map { it.toDtoOut() },
                page = page.page,
                size = page.size,
                totalElements = page.totalElements,
                totalPages = page.totalPages,
            ),
        )
    }
}
