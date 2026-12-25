package org.plantaludum.base.feedback.application.port.out

import arrow.core.Either
import org.plantaludum.base.feedback.domain.PendingFeedback
import org.plantaludum.common.workflow.WorkflowError
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The right of one worker to forward [feedback], for a limited time. */
internal data class FeedbackLease(
    val feedback: PendingFeedback,
    val token: UUID,
)

/**
 * The stored feedbacks, which are also the queue of the forwarding. Every write that takes a
 * lease does nothing and says so when the lease is lost or over, so that a slow worker cannot
 * undo the work of the one that took the feedback after it.
 */
internal interface FeedbackStorePort {

    /** Stores a feedback that is due for forwarding at once. */
    suspend fun insert(feedback: PendingFeedback): Either<WorkflowError, Unit>

    /** Takes the feedback that has been due for the longest, or null when none is due. */
    suspend fun claim(): FeedbackLease?

    /**
     * Records the issue and erases the message, the device information and the email in the same
     * write. Returns whether the lease still held.
     */
    suspend fun markForwarded(lease: FeedbackLease, issueIdentifier: String, at: Instant): Boolean

    /**
     * Schedules another try after a delay that grows with the number of tries, or after
     * [minimumDelay] when it is longer. Returns the number of failed tries, or null when the lease
     * was lost.
     */
    suspend fun retry(lease: FeedbackLease, minimumDelay: Duration?): Int?

    /** Sets the feedback aside, whole, so that it is never claimed again. */
    suspend fun reject(lease: FeedbackLease): Boolean
}
