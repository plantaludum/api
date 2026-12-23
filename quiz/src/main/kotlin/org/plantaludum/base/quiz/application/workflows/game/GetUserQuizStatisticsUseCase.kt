package org.plantaludum.base.quiz.application.workflows.game

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatistics
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizStatisticsQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidTimeZoneError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDayDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizStatisticsLookupFailedError
import org.plantaludum.base.quiz.application.port.out.game.ReadUserQuizStatisticsPort
import org.plantaludum.base.quiz.domain.game.PlayWeek
import org.plantaludum.common.application.error.ApplicationError
import java.time.Clock
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The week is the one that contains the time of [clock], not a time sent by the caller: a caller
 * whose own clock is wrong still gets the current week.
 */
internal class GetUserQuizStatisticsUseCase(
    private val statistics: ReadUserQuizStatisticsPort,
    private val clock: Clock = Clock.systemUTC(),
) : GetUserQuizStatistics {

    override suspend fun execute(query: GetUserQuizStatisticsQuery): Either<ApplicationError, UserQuizStatisticsDtoOut> =
        either {
            val zone = zoneOf(query.timeZone).bind()
            val week = PlayWeek.containing(clock.instant(), zone)
            val completedGameCount = statistics.countCompleted(query.userId)
                .mapLeft { UserQuizStatisticsLookupFailedError("Completed games count failed: ${it.message}") }
                .bind()
            val endTimes = statistics.findCompletedEndTimes(query.userId, week.start, week.endExclusive)
                .mapLeft { UserQuizStatisticsLookupFailedError("Completed games of the week lookup failed: ${it.message}") }
                .bind()
            UserQuizStatisticsDtoOut(
                completedGameCount = completedGameCount,
                week = week.countByDay(endTimes).map { UserQuizStatisticsDayDtoOut(it.date, it.completedGameCount) },
            )
        }

    private fun zoneOf(timeZone: String?): Either<ApplicationError, ZoneId> {
        if (timeZone == null) return Either.Right(ZoneOffset.UTC)
        return try {
            Either.Right(ZoneId.of(timeZone))
        } catch (_: DateTimeException) {
            // The value is not quoted: it is free text from the request.
            Either.Left(InvalidTimeZoneError("timeZone is not a known time zone identifier"))
        }
    }
}
