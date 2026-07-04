package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.common.workflow.WorkflowError

internal interface FindMediaPort {
    suspend fun findImagesByTaxonId(taxonId: Long, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>>
}
