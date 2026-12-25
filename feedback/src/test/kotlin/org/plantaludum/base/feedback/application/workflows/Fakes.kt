package org.plantaludum.base.feedback.application.workflows

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.base.feedback.application.port.out.FeedbackLease
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.application.port.out.IssueCreation
import org.plantaludum.base.feedback.application.port.out.IssueTrackerPort
import org.plantaludum.base.feedback.domain.FeedbackIssue
import org.plantaludum.base.feedback.domain.PendingFeedback
import org.plantaludum.common.workflow.WorkflowError
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Keeps the feedbacks in memory, in the order they were stored, without leases that expire. */
internal class FakeFeedbackStore : FeedbackStorePort {
    val pending = mutableListOf<PendingFeedback>()
    val forwarded = mutableMapOf<String, Pair<String, Instant>>()
    val rejected = mutableListOf<PendingFeedback>()
    val retries = mutableListOf<Pair<String, Duration?>>()
    private val failures = mutableMapOf<String, Int>()
    var failWith: WorkflowError? = null

    override suspend fun insert(feedback: PendingFeedback): Either<WorkflowError, Unit> {
        failWith?.let { return it.left() }
        pending += feedback
        return Unit.right()
    }

    override suspend fun claim(): FeedbackLease? = pending.firstOrNull()?.let { FeedbackLease(it, UUID.randomUUID()) }

    override suspend fun markForwarded(lease: FeedbackLease, issueIdentifier: String, at: Instant): Boolean {
        pending.remove(lease.feedback)
        forwarded[lease.feedback.id] = issueIdentifier to at
        return true
    }

    override suspend fun retry(lease: FeedbackLease, minimumDelay: Duration?): Int {
        retries += lease.feedback.id to minimumDelay
        return failures.merge(lease.feedback.id, 1, Int::plus)!!
    }

    override suspend fun reject(lease: FeedbackLease): Boolean {
        pending.remove(lease.feedback)
        rejected += lease.feedback
        return true
    }
}

/** Answers the queued results in order, then creates every issue. */
internal class FakeIssueTracker(vararg results: IssueCreation) : IssueTrackerPort {
    private val queued = ArrayDeque(results.toList())
    val issues = mutableListOf<FeedbackIssue>()

    override suspend fun create(issue: FeedbackIssue): IssueCreation {
        issues += issue
        return queued.removeFirstOrNull() ?: IssueCreation.Created("PLANT-${issues.size}")
    }
}
