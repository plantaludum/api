package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindPhotoSourcesPort {
    /**
     * One page of the datasets marked as having a displayable photo, ordered by title without
     * regard to case, then by dataset key, the datasets without a title last. It reads the dataset
     * table only.
     */
    suspend fun findPhotoSources(page: PageQuery): Either<WorkflowError, PagedResult<DatasetInformation>>
}
