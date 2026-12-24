package org.plantaludum.base.user.domain

import java.time.Instant

/** Answer of an account to the usage statistics consent. Only the last answer is kept. */
internal sealed interface UsageStatisticsConsent {

    data object NotAnswered : UsageStatisticsConsent

    sealed interface Answered : UsageStatisticsConsent {
        val answeredAt: Instant
    }

    data class Accepted(override val answeredAt: Instant) : Answered

    data class Refused(override val answeredAt: Instant) : Answered

    companion object {
        fun answered(accepted: Boolean, answeredAt: Instant): Answered =
            if (accepted) Accepted(answeredAt) else Refused(answeredAt)
    }
}
