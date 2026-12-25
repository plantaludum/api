package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/** The information kept about the dataset of each stored observation, and when to read it again. */
internal interface DatasetInformationStorePort {
    /**
     * Marks each dataset by whether at least one photo of its observations is displayable, and
     * returns the number of datasets whose mark changed.
     */
    suspend fun refreshDisplayablePhotoFlags(): Either<WorkflowError, Int>

    /**
     * At most [limit] keys of the datasets due for a reading at [now]: those never read, then those
     * whose next reading date is past, the longest overdue first.
     */
    suspend fun findDueForReading(now: Instant, limit: Int): Either<WorkflowError, List<String>>

    /** Replaces everything kept about the dataset with [information], a missing field included. */
    suspend fun storeCompleteReading(information: DatasetInformation, readAt: Instant, nextReadAt: Instant): Either<WorkflowError, Unit>

    /**
     * Replaces the title, the DOI, the licence and the citation with those of [information], and
     * keeps the publisher name and the date of the last complete reading as they are.
     */
    suspend fun storeReadingWithoutPublisher(information: DatasetInformation, nextReadAt: Instant): Either<WorkflowError, Unit>

    /** Keeps everything known about the dataset and only moves its next reading to [nextReadAt]. */
    suspend fun postponeReading(datasetKey: String, nextReadAt: Instant): Either<WorkflowError, Unit>
}
