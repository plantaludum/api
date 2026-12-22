package org.plantaludum.base.observation.application.workflows

import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.fields
import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isLessThanOrEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.AttachResult
import org.plantaludum.base.observation.application.port.out.BatchState
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.LEGACY_ENRICHMENT_DATASET
import org.plantaludum.base.observation.application.port.out.DownloadHistory
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.domain.EnrichmentOutcome
import org.plantaludum.base.observation.domain.EnrichmentReason
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class ProcessTaxonObservationsEnrichmentDownloadUseCaseTest {
    private val now = Instant.parse("2026-12-15T12:00:00Z")
    private val max = 3_000_000L

    private fun run(lease: org.plantaludum.base.observation.application.port.out.BatchLease, gbif: ScriptedGbif): RecordingBatchStore {
        val store = RecordingBatchStore(remote = lease)
        val prepare = PrepareTaxonObservationsEnrichmentDownloadUseCase(store, gbif, QUIZ_FILTER, FakeTaxonResolutionPort(), max)
        runBlocking {
            ProcessTaxonObservationsEnrichmentDownloadUseCase(store, prepare, gbif, QUIZ_FILTER, Clock.fixed(now, ZoneOffset.UTC), max).processNext()
        }
        return store
    }

    private fun status(value: String, total: Long? = 10, link: String? = null) = GbifDownloadStatus("KEY", value, total, 100, link, null)

    @Test
    fun `an accepted request stores its key and sends exactly one POST`() {
        val gbif = ScriptedGbif()
        val store = run(batchLease(BatchState.SUBMITTING), gbif)
        assertThat(store.calls).isEqualTo(listOf(StoreCall.Attach("KEY")))
        assertThat(gbif.submits).isEqualTo(1)
    }

    @Test
    fun `an ambiguous POST becomes uncertain and is never sent a second time`() {
        val gbif = ScriptedGbif()
        gbif.submitResult = Either.Left(DownloadFailure(DownloadProblem.UNCERTAIN, 503))
        val store = run(batchLease(BatchState.SUBMITTING), gbif)
        assertThat(store.calls.single()).isInstanceOf(StoreCall.Defer::class)
        assertThat((store.calls.single() as StoreCall.Defer).state).isEqualTo(BatchState.UNCERTAIN)
        assertThat(gbif.submits).isEqualTo(1)
    }

    @Test
    fun `a changed filter fingerprint stops before any POST`() {
        val gbif = ScriptedGbif()
        gbif.fingerprintOf = { "other" }
        val store = run(batchLease(BatchState.SUBMITTING), gbif)
        assertThat(gbif.submits).isEqualTo(0)
        assertThat((store.calls.single() as StoreCall.Defer).state).isEqualTo(BatchState.UNCERTAIN)
    }

    @Test
    fun `quota keeps Retry-After and certain refusals are recorded without a retry`() {
        val quota = ScriptedGbif().apply { submitResult = Either.Left(DownloadFailure(DownloadProblem.QUOTA, 429, Duration.ofHours(1))) }
        assertThat(run(batchLease(BatchState.SUBMITTING), quota).calls).isEqualTo(listOf(StoreCall.Quota(Duration.ofHours(1))))
        val refused = ScriptedGbif().apply { submitResult = Either.Left(DownloadFailure(DownloadProblem.REFUSED, 403)) }
        assertThat(run(batchLease(BatchState.SUBMITTING), refused).calls)
            .isEqualTo(listOf(StoreCall.Fail(EnrichmentReason.SUBMISSION_REFUSED, EnrichmentOutcome.FAILED)))
        val noAccount = ScriptedGbif().apply { submitResult = Either.Left(DownloadFailure(DownloadProblem.MISSING_ACCOUNT)) }
        assertThat(run(batchLease(BatchState.SUBMITTING), noAccount).calls)
            .isEqualTo(listOf(StoreCall.Fail(EnrichmentReason.ACCOUNT_MISSING, EnrichmentOutcome.FAILED)))
        assertThat(refused.submits + quota.submits + noAccount.submits).isEqualTo(3)
    }

    @Test
    fun `reconciliation attaches only a single verified match`() {
        val one = ScriptedGbif().apply { historyResult = Either.Right(DownloadHistory(setOf("FOUND"), false)) }
        assertThat(run(batchLease(BatchState.UNCERTAIN), one).calls).isEqualTo(listOf(StoreCall.Attach("FOUND")))
        val two = ScriptedGbif().apply { historyResult = Either.Right(DownloadHistory(setOf("X", "Y"), false)) }
        val ambiguous = run(batchLease(BatchState.UNCERTAIN), two)
        assertThat(ambiguous.calls.none { it is StoreCall.Attach }).isEqualTo(true)
        assertThat(two.submits).isEqualTo(0)
    }

    @Test
    fun `a request frozen under the former single dataset predicate is still recognised, and only then`() {
        val frozen = batchLease(BatchState.UNCERTAIN)
        val legacy = ScriptedGbif().apply {
            historyResult = Either.Right(DownloadHistory(setOf("FOUND"), false))
            fingerprintOf = { if (it.datasetKey == LEGACY_ENRICHMENT_DATASET && !it.humanObservationsOnly) "fp" else "new" }
        }
        assertThat(run(frozen, legacy).calls).isEqualTo(listOf(StoreCall.Attach("FOUND")))
        val unknown = ScriptedGbif().apply {
            historyResult = Either.Right(DownloadHistory(setOf("FOUND"), false))
            fingerprintOf = { "new" }
        }
        assertThat(run(frozen, unknown).calls.none { it is StoreCall.Attach }).isEqualTo(true)
    }

    @Test
    fun `an empty history never re-arms the submission`() {
        val gbif = ScriptedGbif().apply { historyResult = Either.Right(DownloadHistory(emptySet(), false)) }
        val store = run(batchLease(BatchState.UNCERTAIN), gbif)
        val defer = store.calls.filterIsInstance<StoreCall.Defer>().single()
        assertThat(defer.state).isEqualTo(BatchState.UNCERTAIN)
        assertThat(defer.error).isEqualTo("SUBMISSION_UNVERIFIED")
        assertThat(gbif.submits).isEqualTo(0)
        assertThat(store.calls.none { it is StoreCall.Fail || it is StoreCall.Attach }).isEqualTo(true)
    }

    @Test
    fun `an unreadable history keeps the batch uncertain and counts the attempt`() {
        val gbif = ScriptedGbif().apply { historyResult = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE)) }
        val defer = run(batchLease(BatchState.UNCERTAIN, attempts = 1), gbif).calls.single() as StoreCall.Defer
        assertThat(defer.attempts).isEqualTo(2)
        assertThat(defer.state).isEqualTo(BatchState.UNCERTAIN)
    }

    @Test
    fun `a succeeded download moves to saving and a running one is polled again in a minute`() {
        val done = ScriptedGbif().apply { pollResult = Either.Right(status("SUCCEEDED", link = "https://x/y.zip")) }
        assertThat((run(batchLease(BatchState.POLLING, "KEY"), done).calls.single() as StoreCall.Defer).state).isEqualTo(BatchState.READY_TO_SAVE)
        val running = ScriptedGbif().apply { pollResult = Either.Right(status("RUNNING")) }
        val defer = run(batchLease(BatchState.POLLING, "KEY"), running).calls.single() as StoreCall.Defer
        assertThat(defer.delay).isEqualTo(Duration.ofSeconds(60))
    }

    @Test
    fun `failed remote statuses and oversized archives end differently`() {
        val failed = ScriptedGbif().apply { pollResult = Either.Right(status("KILLED")) }
        assertThat(run(batchLease(BatchState.POLLING, "KEY"), failed).calls)
            .isEqualTo(listOf(StoreCall.Fail(EnrichmentReason.REMOTE_FAILURE, EnrichmentOutcome.FAILED)))
        val huge = ScriptedGbif().apply { pollResult = Either.Right(status("SUCCEEDED", total = max + 1, link = "https://x/y.zip")) }
        assertThat(run(batchLease(BatchState.POLLING, "KEY"), huge).calls)
            .isEqualTo(listOf(StoreCall.Hold(EnrichmentReason.LIMIT, EnrichmentOutcome.OVERSIZE)))
    }

    @Test
    fun `poll errors back off 1 minute then 2 with a positive jitter and respect Retry-After`() {
        val gbif = ScriptedGbif().apply { pollResult = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE)) }
        val first = run(batchLease(BatchState.POLLING, "KEY", attempts = 0), gbif).calls.single() as StoreCall.Defer
        assertThat(first.delay).isGreaterThanOrEqualTo(Duration.ofSeconds(61))
        assertThat(first.delay).isLessThanOrEqualTo(Duration.ofSeconds(80))
        val second = run(batchLease(BatchState.POLLING, "KEY", attempts = 1), gbif).calls.single() as StoreCall.Defer
        assertThat(second.delay).isGreaterThanOrEqualTo(Duration.ofSeconds(121))
        val limited = ScriptedGbif().apply { pollResult = Either.Left(DownloadFailure(DownloadProblem.QUOTA, 429, Duration.ofHours(1))) }
        val waiting = run(batchLease(BatchState.POLLING, "KEY"), limited).calls.single() as StoreCall.Defer
        assertThat(waiting.delay).isGreaterThanOrEqualTo(Duration.ofHours(1))
    }

    @Test
    fun `five consecutive errors or a day without progress suspend a live request`() {
        val broken = ScriptedGbif().apply { pollResult = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE)) }
        assertThat((run(batchLease(BatchState.POLLING, "KEY", attempts = 4), broken).calls.single() as StoreCall.Defer).state)
            .isEqualTo(BatchState.SUSPENDED)
        val stalled = ScriptedGbif().apply { pollResult = Either.Right(status("RUNNING")) }
        val lease = batchLease(BatchState.POLLING, "KEY", remoteStatus = "RUNNING", lastProgressAt = now.minus(Duration.ofHours(25)))
        assertThat((run(lease, stalled).calls.single() as StoreCall.Defer).state).isEqualTo(BatchState.SUSPENDED)
    }

    @Test
    fun `a late DOI is read again without importing`() {
        val gbif = ScriptedGbif().apply { pollResult = Either.Right(GbifDownloadStatus("KEY", "SUCCEEDED", 10, 100, "https://x/y.zip", "10.15468/x")) }
        val defer = run(batchLease(BatchState.DONE, "KEY"), gbif).calls.single() as StoreCall.Defer
        assertThat(defer.state).isEqualTo(BatchState.DONE)
    }

    @Test
    fun `reconciliation tolerates a clock skew of five minutes around the submission window`() {
        val gbif = ScriptedGbif()
        val lease = batchLease(BatchState.UNCERTAIN)
        run(lease, gbif)
        assertThat(gbif.historyWindow).isEqualTo(
            lease.frozenAt.minus(Duration.ofMinutes(5)) to lease.frozenAt.plus(Duration.ofMinutes(6)),
        )
        assertThat(gbif.submits).isEqualTo(0)
    }

    @Test
    fun `a verified key that cannot be attached while another batch is active stays uncertain and visible`() {
        val gbif = ScriptedGbif().apply { historyResult = Either.Right(DownloadHistory(setOf("KEY"), true)) }
        val store = RecordingBatchStore(remote = batchLease(BatchState.UNCERTAIN)).apply { attachResult = AttachResult.ACCOUNT_BUSY }
        process(store, gbif)
        assertThat(store.calls).isEqualTo(listOf(
            StoreCall.Attach("KEY"), StoreCall.Grant(Duration.ZERO),
            StoreCall.Defer(BatchState.UNCERTAIN, Duration.ofSeconds(60), "ATTACH_ACCOUNT_BUSY", 0),
        ))
        assertThat(gbif.submits).isEqualTo(0)
    }

    @Test
    fun `a key held by another batch is recorded as a conflict and never posted again`() {
        val gbif = ScriptedGbif().apply { historyResult = Either.Right(DownloadHistory(setOf("KEY"), false)) }
        val store = RecordingBatchStore(remote = batchLease(BatchState.UNCERTAIN)).apply { attachResult = AttachResult.KEY_IN_USE }
        process(store, gbif)
        assertThat((store.calls.last() as StoreCall.Defer).error).isEqualTo("DOWNLOAD_KEY_CONFLICT")
        assertThat((store.calls.last() as StoreCall.Defer).state).isEqualTo(BatchState.UNCERTAIN)
    }

    @Test
    fun `an accepted POST that finds the account busy stays uncertain without a second POST`() {
        val gbif = ScriptedGbif()
        val store = RecordingBatchStore(remote = batchLease(BatchState.SUBMITTING)).apply { attachResult = AttachResult.ACCOUNT_BUSY }
        process(store, gbif)
        assertThat((store.calls.last() as StoreCall.Defer).error).isEqualTo("ATTACH_ACCOUNT_BUSY")
        assertThat(gbif.submits).isEqualTo(1)
    }

    private fun process(store: RecordingBatchStore, gbif: ScriptedGbif) {
        val prepare = PrepareTaxonObservationsEnrichmentDownloadUseCase(store, gbif, QUIZ_FILTER, FakeTaxonResolutionPort(), max)
        runBlocking {
            ProcessTaxonObservationsEnrichmentDownloadUseCase(store, prepare, gbif, QUIZ_FILTER, Clock.fixed(now, ZoneOffset.UTC), max).processNext()
        }
    }

    private fun unreachable(problem: DownloadProblem = DownloadProblem.UNAVAILABLE, retryAfter: Duration? = null) =
        ScriptedGbif().apply { pollResult = Either.Left(DownloadFailure(problem, null, retryAfter)) }

    private fun suspended(attempts: Int, lastError: String = "POLL_UNAVAILABLE", lastProgressAt: Instant = now) =
        batchLease(BatchState.SUSPENDED, "KEY", attempts = attempts, remoteStatus = "RUNNING", lastProgressAt = lastProgressAt, lastError = lastError)

    private fun deferred(lease: org.plantaludum.base.observation.application.port.out.BatchLease, gbif: ScriptedGbif) =
        run(lease, gbif).calls.single() as StoreCall.Defer

    @Test
    fun `a suspended batch that GBIF answers again resumes with a read and no POST`() {
        val running = ScriptedGbif().apply { pollResult = Either.Right(status("RUNNING")) }
        val resumed = deferred(suspended(attempts = 7), running)
        assertThat(resumed.state).isEqualTo(BatchState.POLLING)
        assertThat(resumed.attempts).isEqualTo(0)
        assertThat(resumed.error).isEqualTo(null)
        val ready = ScriptedGbif().apply { pollResult = Either.Right(status("SUCCEEDED", link = "https://api.gbif.org/k.zip")) }
        assertThat(deferred(suspended(attempts = 7), ready).state).isEqualTo(BatchState.READY_TO_SAVE)
        val killed = ScriptedGbif().apply { pollResult = Either.Right(status("KILLED")) }
        assertThat(run(suspended(attempts = 7), killed).calls)
            .isEqualTo(listOf(StoreCall.Fail(EnrichmentReason.REMOTE_FAILURE, EnrichmentOutcome.FAILED)))
        assertThat(running.submits + ready.submits + killed.submits).isEqualTo(0)
    }

    @Test
    fun `probes of a long outage space out to one per hour and never give up`() {
        val expected = mapOf(0 to 30L, 5 to 30L, 6 to 60L, 10 to 60L)
        for ((attempts, minutes) in expected) {
            val probe = deferred(suspended(attempts), unreachable())
            assertThat(probe.state).isEqualTo(BatchState.SUSPENDED)
            assertThat(probe.delay).isGreaterThanOrEqualTo(Duration.ofMinutes(minutes).plusSeconds(1))
            assertThat(probe.delay).isLessThanOrEqualTo(Duration.ofMinutes(minutes).plusSeconds(20))
            assertThat(probe.attempts).isEqualTo((attempts + 1).coerceIn(6, 10))
        }
        val limited = deferred(suspended(5), unreachable(DownloadProblem.QUOTA, Duration.ofHours(3)))
        assertThat(limited.delay).isEqualTo(Duration.ofHours(3))
    }

    @Test
    fun `the first suspension of a stalled download waits fifteen minutes, not one`() {
        val running = ScriptedGbif().apply { pollResult = Either.Right(status("RUNNING")) }
        val stale = now.minus(Duration.ofHours(25))
        val first = deferred(batchLease(BatchState.POLLING, "KEY", remoteStatus = "RUNNING", lastProgressAt = stale), running)
        assertThat(first.state).isEqualTo(BatchState.SUSPENDED)
        assertThat(first.error).isEqualTo("POLL_STALLED")
        assertThat(first.delay).isGreaterThanOrEqualTo(Duration.ofMinutes(15))
        val later = deferred(suspended(attempts = 6, lastError = "POLL_STALLED", lastProgressAt = stale), running)
        assertThat(later.state).isEqualTo(BatchState.SUSPENDED)
        assertThat(later.delay).isGreaterThanOrEqualTo(Duration.ofMinutes(30))
    }

    @Test
    fun `a suspension due to age establishes the same persisted backoff as five failed reads`() {
        val aged = batchLease(BatchState.POLLING, "KEY", lastProgressAt = now.minus(Duration.ofHours(25)))
        val first = deferred(aged, unreachable())
        assertThat(first.state).isEqualTo(BatchState.SUSPENDED)
        assertThat(first.attempts).isEqualTo(5)
        val next = deferred(suspended(attempts = first.attempts), unreachable())
        assertThat(next.delay).isGreaterThanOrEqualTo(Duration.ofMinutes(30))
    }

    @Test
    fun `only a repeated definitive refusal stops the automatic probes`() {
        val refused = unreachable(DownloadProblem.REFUSED)
        val once = deferred(suspended(attempts = 6), refused)
        assertThat(once.error).isEqualTo("POLL_REFUSED")
        val twice = deferred(suspended(attempts = 7, lastError = "POLL_REFUSED"), refused)
        assertThat(twice.state).isEqualTo(BatchState.SUSPENDED)
        assertThat(twice.error).isEqualTo("POLL_REFUSED_FINAL")
        val early = deferred(batchLease(BatchState.POLLING, "KEY", attempts = 1, lastError = "POLL_REFUSED"), refused)
        assertThat(early.state).isEqualTo(BatchState.POLLING)
        assertThat(early.error).isEqualTo("POLL_REFUSED")
        val interrupted = deferred(suspended(attempts = 7, lastError = "POLL_REFUSED"), unreachable())
        assertThat(interrupted.error).isEqualTo("POLL_UNAVAILABLE")
    }

    @Test
    fun `the records of a batch carry its identifier as context and their values as fields`() {
        LogCapture(ProcessTaxonObservationsEnrichmentDownloadUseCase::class.java.name).use { capture ->
            val lease = batchLease(BatchState.SUBMITTING)
            val gbif = ScriptedGbif()
            gbif.submitResult = Either.Left(DownloadFailure(DownloadProblem.UNCERTAIN, 503))
            run(lease, gbif)

            val record = capture.record("GBIF enrichment batch submission requires reconciliation")
            assertThat(record.context[LogFields.BATCH_ID]).isEqualTo(lease.id.toString())
            assertThat(record.fields).isEqualTo(mapOf<String, Any?>(LogFields.ERROR_TYPE to DownloadProblem.UNCERTAIN))
        }
    }
}
