package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.SpeciesPhoto
import org.plantaludum.common.workflow.WorkflowError

internal interface FindRandomPhotosPort {
    /**
     * At most [count] displayable photos drawn at random from the stored observations, at most one
     * per species, in no particular order. Fewer when fewer species have a displayable photo. It
     * reads the database only.
     */
    suspend fun findRandomSpeciesPhotos(count: Int): Either<WorkflowError, List<SpeciesPhoto>>
}
