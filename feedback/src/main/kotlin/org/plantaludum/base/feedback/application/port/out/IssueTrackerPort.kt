package org.plantaludum.base.feedback.application.port.out

import org.plantaludum.base.feedback.domain.FeedbackIssue
import java.time.Duration

/**
 * [reason] is a short code or a class name. It never holds a text written by the issue tracker,
 * which can quote the title or the description of the issue.
 */
internal sealed interface IssueCreation {

    /** [identifier] is the identifier the issue tracker shows for the issue, such as `ABC-123`. */
    data class Created(val identifier: String) : IssueCreation

    /** The same issue can succeed later. [retryAfter] is the delay the issue tracker asks for. */
    data class Failed(val reason: String, val retryAfter: Duration? = null) : IssueCreation

    /** The issue tracker refuses the content of the issue: the same issue would be refused again. */
    data class Refused(val reason: String) : IssueCreation
}

internal fun interface IssueTrackerPort {
    /** Never throws for a failure of the issue tracker or of the network: it answers [IssueCreation.Failed]. */
    suspend fun create(issue: FeedbackIssue): IssueCreation
}
