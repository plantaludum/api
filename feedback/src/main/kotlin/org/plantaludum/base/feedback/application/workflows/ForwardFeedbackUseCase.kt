package org.plantaludum.base.feedback.application.workflows

import org.plantaludum.base.feedback.application.port.`in`.ForwardFeedback
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.application.port.out.IssueCreation
import org.plantaludum.base.feedback.application.port.out.IssueTrackerPort
import org.plantaludum.base.feedback.domain.toIssue
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import java.time.Clock

/**
 * Forwards one stored feedback to the issue tracker. A feedback is forwarded at least once: when
 * the process stops after the issue is created and before it is recorded, the next pass creates a
 * second issue.
 *
 * No record holds the message or the email of a feedback: it is named by its identifier only.
 */
internal class ForwardFeedbackUseCase(
    private val store: FeedbackStorePort,
    private val tracker: IssueTrackerPort,
    private val clock: Clock = Clock.systemUTC(),
) : ForwardFeedback {
    private val log = structuredLogger(ForwardFeedbackUseCase::class)

    override suspend fun forwardNext(): Boolean {
        val lease = store.claim() ?: return false
        val feedbackId = lease.feedback.id
        when (val creation = tracker.create(lease.feedback.toIssue())) {
            is IssueCreation.Created -> store.markForwarded(lease, creation.identifier, clock.instant())

            is IssueCreation.Failed -> {
                val failures = store.retry(lease, creation.retryAfter)
                if (failures == FAILURES_WORTH_A_WARNING) {
                    log.atWarn {
                        message = "Feedback still not forwarded after several tries"
                        fields(
                            LogFields.FEEDBACK_ID to feedbackId,
                            LogFields.ERROR_TYPE to creation.reason,
                            "failures" to failures,
                        )
                    }
                }
            }

            is IssueCreation.Refused -> {
                store.reject(lease)
                log.atError {
                    message = "Feedback refused by the issue tracker and set aside"
                    fields(LogFields.FEEDBACK_ID to feedbackId, LogFields.ERROR_TYPE to creation.reason)
                }
            }
        }
        return true
    }

    private companion object {
        const val FAILURES_WORTH_A_WARNING = 5
    }
}
