package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/** What one pass did. [complete], [withoutPublisher] and [failed] count the datasets read from GBIF. */
internal data class DatasetInformationPass(
    val marksChanged: Int,
    val complete: Int,
    val withoutPublisher: Int,
    val failed: Int,
) {
    val idle: Boolean = marksChanged == 0 && complete == 0 && withoutPublisher == 0 && failed == 0
}

/**
 * One pass over the stored datasets: it marks those that have a displayable photo, then reads from
 * GBIF a batch of the datasets due for a reading. A GBIF failure is counted in the result; a Left
 * is a failure of the storage, after which nothing more was read.
 */
internal fun interface RunDatasetInformationPass {
    suspend fun runPass(): Either<WorkflowError, DatasetInformationPass>
}
