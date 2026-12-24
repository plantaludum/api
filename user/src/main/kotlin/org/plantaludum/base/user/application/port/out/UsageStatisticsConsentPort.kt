package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

internal interface UsageStatisticsConsentPort {

    /** An account without a stored answer reads as [UsageStatisticsConsent.NotAnswered]. */
    suspend fun find(userId: UserId): Either<WorkflowError, UsageStatisticsConsent>

    /**
     * Replaces the answer of the account, whatever the previous one was. Returns the answer as it
     * is stored, so that a later [find] gives an equal value.
     */
    suspend fun record(userId: UserId, accepted: Boolean, at: Instant): Either<WorkflowError, UsageStatisticsConsent.Answered>

    /**
     * Returns whether an answer was removed. Takes a raw id because the caller removes the data of
     * accounts read from the directory, whose ids are not validated.
     */
    suspend fun delete(userId: String): Either<WorkflowError, Boolean>
}
