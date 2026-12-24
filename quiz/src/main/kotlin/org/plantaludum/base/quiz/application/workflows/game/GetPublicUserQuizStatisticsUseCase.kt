package org.plantaludum.base.quiz.application.workflows.game

import arrow.core.Either
import arrow.core.flatMap
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetPublicUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.UserProfileNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDtoOut
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.common.application.error.ApplicationError

/**
 * The statistics of a user for any caller, served only while the user has a recorded profile.
 *
 * The profile check is what keeps the games of a deleted account unreadable: the recorded games
 * outlive the account, so without the check the statistics would answer for any id. An id that is
 * not a valid account id has no profile and is refused the same way.
 *
 * The check and the read are two separate reads. An account deleted between them is answered
 * once with its figures.
 */
internal class GetPublicUserQuizStatisticsUseCase(
    private val userProfileApi: UserProfileApi,
    private val getUserQuizStatistics: GetUserQuizStatistics,
) : GetPublicUserQuizStatistics {

    override suspend fun execute(
        query: GetPublicUserQuizStatisticsQuery,
    ): Either<ApplicationError, UserQuizStatisticsDtoOut> =
        userProfileApi.getUsernames(GetUsernamesQuery(setOf(query.userId))).flatMap { profiles ->
            if (query.userId in profiles.usernames) {
                getUserQuizStatistics.execute(GetUserQuizStatisticsQuery(query.userId, query.timeZone))
            } else {
                // The message does not quote the id, because it is free text from the request.
                Either.Left(UserProfileNotFoundError("No profile is recorded for this user."))
            }
        }
}
