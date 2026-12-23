package org.plantaludum.base.quiz.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.domain.game.PlayWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class PlayWeekTest {

    private val paris = ZoneId.of("Europe/Paris")

    private fun PlayWeek.counts(vararg endTimes: String) =
        countByDay(endTimes.map(Instant::parse)).map { it.completedGameCount }

    @Test
    fun `the week lists seven dates from Monday to Sunday around the instant`() {
        // Saturday 26 December 2026.
        val week = PlayWeek.containing(Instant.parse("2026-12-26T10:00:00Z"), ZoneOffset.UTC)

        assertThat(week.countByDay(emptyList()).map { it.date })
            .isEqualTo((21..27).map { LocalDate.of(2026, 12, it) })
        assertThat(week.start).isEqualTo(Instant.parse("2026-12-21T00:00:00Z"))
        assertThat(week.endExclusive).isEqualTo(Instant.parse("2026-12-28T00:00:00Z"))
    }

    @Test
    fun `one game on Tuesday and two on Friday give two active days`() {
        val week = PlayWeek.containing(Instant.parse("2026-12-26T10:00:00Z"), ZoneOffset.UTC)

        assertThat(week.counts("2026-12-22T09:00:00Z", "2026-12-25T09:00:00Z", "2026-12-25T21:00:00Z"))
            .isEqualTo(listOf(0, 1, 0, 0, 2, 0, 0))
    }

    @Test
    fun `a game ended around midnight counts on the date of the zone`() {
        val instant = Instant.parse("2026-12-23T10:00:00Z")

        assertThat(PlayWeek.containing(instant, paris).counts("2026-12-22T23:30:00Z"))
            .isEqualTo(listOf(0, 0, 1, 0, 0, 0, 0))
        assertThat(PlayWeek.containing(instant, ZoneOffset.UTC).counts("2026-12-22T23:30:00Z"))
            .isEqualTo(listOf(0, 1, 0, 0, 0, 0, 0))
    }

    @Test
    fun `a game of the previous week counts on no day`() {
        val week = PlayWeek.containing(Instant.parse("2026-12-23T10:00:00Z"), ZoneOffset.UTC)

        assertThat(week.counts("2026-12-20T18:00:00Z")).isEqualTo(listOf(0, 0, 0, 0, 0, 0, 0))
    }

    @Test
    fun `the week is the one of the zone, not the one of UTC`() {
        // Sunday 27 December 23:30 in UTC is already Monday 28 December in Paris.
        val week = PlayWeek.containing(Instant.parse("2026-12-27T23:30:00Z"), paris)

        assertThat(week.countByDay(emptyList()).first().date).isEqualTo(LocalDate.of(2026, 12, 28))
    }

    @Test
    fun `a game after the clock change of 29 March 2026 in Paris counts on Monday 30 March`() {
        val week = PlayWeek.containing(Instant.parse("2026-03-31T10:00:00Z"), paris)

        assertThat(week.countByDay(emptyList()).map { it.date })
            .isEqualTo(listOf(30, 31).map { LocalDate.of(2026, 3, it) } + (1..5).map { LocalDate.of(2026, 4, it) })
        // 22:30 UTC on Sunday 29 March is 00:30 on Monday in Paris, which is at UTC+2 since that day.
        assertThat(week.counts("2026-03-29T22:30:00Z")).isEqualTo(listOf(1, 0, 0, 0, 0, 0, 0))
        assertThat(week.start).isEqualTo(Instant.parse("2026-03-29T22:00:00Z"))
    }

    @Test
    fun `the week of the clock change holds a day of 23 hours and still seven dates`() {
        val week = PlayWeek.containing(Instant.parse("2026-03-25T10:00:00Z"), paris)

        // Monday 23 March starts at UTC+1 and Monday 30 March at UTC+2: the week lasts 167 hours.
        assertThat(java.time.Duration.between(week.start, week.endExclusive).toHours()).isEqualTo(167L)
        assertThat(week.counts("2026-03-29T21:30:00Z", "2026-03-28T23:30:00Z")).isEqualTo(listOf(0, 0, 0, 0, 0, 0, 2))
    }
}
