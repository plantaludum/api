package org.plantaludum.common.enrichment

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class RefreshGuardTest {

    private val now = Instant.parse("2026-11-30T12:00:00Z")
    private val ttl = Duration.ofDays(7)
    private val failedTtl = Duration.ofHours(1)

    private fun due(outcome: RefreshOutcome, age: Duration) =
        RefreshGuard.isDue(
            last = RefreshAttempt(at = now.minus(age), outcome = outcome),
            now = now,
            ttl = ttl,
            failedTtl = failedTtl,
        )

    @Test
    fun `a never-attempted target is always due`() {
        assertThat(RefreshGuard.isDue(null, now, ttl, failedTtl)).isTrue()
    }

    @Test
    fun `nothing at source is not retried before the normal ttl`() {
        assertThat(due(RefreshOutcome.NOTHING_AT_SOURCE, Duration.ofDays(2))).isFalse()
    }

    @Test
    fun `nothing at source is retried after the normal ttl`() {
        assertThat(due(RefreshOutcome.NOTHING_AT_SOURCE, Duration.ofDays(8))).isTrue()
    }

    @Test
    fun `a failure is retried after the short failure ttl`() {
        assertThat(due(RefreshOutcome.FAILED, Duration.ofHours(2))).isTrue()
    }

    @Test
    fun `a recent failure is not retried`() {
        assertThat(due(RefreshOutcome.FAILED, Duration.ofMinutes(30))).isFalse()
    }

    @Test
    fun `a failure is retried far sooner than an empty answer`() {
        // 12h old: much younger than the 7d TTL, but well past the 1h failure TTL.
        assertThat(due(RefreshOutcome.FAILED, Duration.ofHours(12))).isTrue()
        assertThat(due(RefreshOutcome.NOTHING_AT_SOURCE, Duration.ofHours(12))).isFalse()
    }

    @Test
    fun `the ttl boundary itself is due`() {
        assertThat(due(RefreshOutcome.NOTHING_AT_SOURCE, ttl)).isTrue()
        assertThat(due(RefreshOutcome.FAILED, failedTtl)).isTrue()
    }

    @Test
    fun `a successful outcome follows the normal ttl`() {
        assertThat(due(RefreshOutcome.REFRESHED, Duration.ofDays(2))).isFalse()
        assertThat(due(RefreshOutcome.REFRESHED, Duration.ofDays(31))).isTrue()
    }
}
