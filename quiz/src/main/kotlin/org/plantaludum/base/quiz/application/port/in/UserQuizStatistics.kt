package org.plantaludum.base.quiz.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.InfrastructureApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.usecase.Query
import java.time.LocalDate

/** [timeZone] is the raw value of the request; `null` stands for UTC. */
data class GetUserQuizStatisticsQuery(val userId: String, val timeZone: String? = null) : Query

/**
 * The statistics of [userId] for any caller. Unlike [GetUserQuizStatisticsQuery], the id comes
 * from the request and may name an account that does not exist. [timeZone] follows the same rule.
 */
data class GetPublicUserQuizStatisticsQuery(val userId: String, val timeZone: String? = null) : Query

@Schema(description = "The play statistics of a user.")
data class UserQuizStatisticsDtoOut(
    @get:Schema(
        description = "Number of games the user completed, on any quiz and at any time. Abandoned games do not count.",
        example = "12",
    )
    val completedGameCount: Int,
    @get:Schema(
        description = "The seven days, from Monday to Sunday, of the week that contains the time of the " +
            "request in the requested time zone.",
    )
    val week: List<UserQuizStatisticsDayDtoOut>,
)

@Schema(description = "One calendar day of the week of the play statistics.")
data class UserQuizStatisticsDayDtoOut(
    @get:Schema(description = "Calendar date of the day in the requested time zone.", example = "2026-12-23")
    val date: LocalDate,
    @get:Schema(description = "Number of games the user completed that ended on this day.", example = "2")
    val completedGameCount: Int,
)

sealed interface UserQuizStatisticsError : ApplicationError

data class InvalidTimeZoneError(override val message: String) : UserQuizStatisticsError, ValidationApplicationError {
    override val code = "INVALID_TIME_ZONE"
    override val metadata: Map<String, String> = emptyMap()
}

data class UserQuizStatisticsLookupFailedError(override val message: String) :
    UserQuizStatisticsError, InfrastructureApplicationError {
    override val code = "QUIZ_STATISTICS_LOOKUP_FAILED"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * No profile is recorded for the user. The code is the one the `user` module answers for a
 * profile that does not exist, so that a caller handles one code for a missing account.
 */
data class UserProfileNotFoundError(override val message: String) : UserQuizStatisticsError, NotFoundApplicationError {
    override val code = "USER_PROFILE_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * Incoming port of the play statistics. It lives in the `quiz` module, not in `quiz-api`, because
 * no other module reads the statistics of a user.
 */
fun interface GetUserQuizStatistics {
    suspend fun execute(query: GetUserQuizStatisticsQuery): Either<ApplicationError, UserQuizStatisticsDtoOut>
}

/**
 * Incoming port of the public play statistics of a user. It answers only for a user who has a
 * recorded profile.
 */
fun interface GetPublicUserQuizStatistics {
    suspend fun execute(query: GetPublicUserQuizStatisticsQuery): Either<ApplicationError, UserQuizStatisticsDtoOut>
}
