package org.plantaludum.base.quiz.domain.game

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal data class PlayWeekDay(val date: LocalDate, val completedGameCount: Int)

/**
 * The seven calendar days, from Monday to Sunday, of a week in [zone]. The days are calendar dates
 * and not blocks of 24 hours: on a week with a clock change, one day lasts 23 or 25 hours, and a
 * game still counts on the date that a clock of [zone] showed when it ended.
 */
internal class PlayWeek private constructor(private val zone: ZoneId, private val monday: LocalDate) {

    val start: Instant = monday.atStartOfDay(zone).toInstant()

    val endExclusive: Instant = monday.plusWeeks(1).atStartOfDay(zone).toInstant()

    /** One entry per day, in order. An end time outside the week counts on no day. */
    fun countByDay(endTimes: Collection<Instant>): List<PlayWeekDay> {
        val counts = endTimes.groupingBy { it.atZone(zone).toLocalDate() }.eachCount()
        return (0L until DAYS).map { offset ->
            val date = monday.plusDays(offset)
            PlayWeekDay(date, counts[date] ?: 0)
        }
    }

    companion object {
        private const val DAYS = 7L

        fun containing(instant: Instant, zone: ZoneId): PlayWeek =
            PlayWeek(zone, instant.atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))
    }
}
