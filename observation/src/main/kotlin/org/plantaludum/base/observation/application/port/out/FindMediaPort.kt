package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.common.workflow.WorkflowError

internal interface FindMediaPort {
    suspend fun findImagesByTaxonId(taxonId: String, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>>

    /** Batch, single-query: at most one matching image per taxon; taxa with none are absent from the map. */
    suspend fun findFirstImageByTaxonIds(taxonIds: List<String>, reuse: MediaReusePolicy): Either<WorkflowError, Map<String, MediaItem>>
}
