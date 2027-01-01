package org.plantaludum.base.observation.adapter.out.async

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonMediaRefreshedEvent
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.observability.ObservationNames
import org.plantaludum.common.observability.ObservationRecorder
import java.time.Duration
import java.util.Collections

class MediaFillSchedulerTest {

    private fun settings(
        enabled: Boolean = true,
        maxQueue: Int = 50,
        breakerFailures: Int = 3,
        breakerCooldown: Duration = Duration.ofSeconds(60),
        searchEnabled: Boolean = true,
        searchMaxQueue: Int = 30,
        searchBurst: Int = 3,
        photosEnabled: Boolean = true,
    ) = MediaFillScheduler.Settings(
        detail = MediaFillScheduler.Lane(enabled, fetchTarget = 20, fetchPages = 2, maxQueue = maxQueue),
        search = MediaFillScheduler.Lane(searchEnabled, fetchTarget = 20, fetchPages = 1, maxQueue = searchMaxQueue),
        photosEnabled = photosEnabled, searchBurst = searchBurst, breakerFailures = breakerFailures, breakerCooldown = breakerCooldown,
    )

    private fun MediaFillScheduler.request(taxonIds: List<String>) = request(taxonIds, FillLane.Detail)

    private fun MediaFillScheduler.search(vararg taxonIds: String, by: String = "alice") =
        request(taxonIds.toList(), FillLane.Search(by))

    /** Starts the worker on a fill that stays open, so that the next requests stay queued. */
    private suspend fun MediaFillScheduler.occupy(recorder: Recorder) {
        recorder.gate = CompletableDeferred()
        request(listOf("blocker"))
        withTimeout(5_000) { while (recorder.commands.isEmpty()) delay(5) }
    }

    private suspend fun Recorder.releaseAndAwait(vararg tickets: Map<String, Deferred<MediaFillResult>>): List<String> {
        gate!!.complete(Unit)
        tickets.forEach { batch -> batch.values.forEach { it.await() } }
        return commands.map { it.taxonId }.drop(1)
    }

    private class Recorder(var outcome: RefreshOutcome = RefreshOutcome.REFRESHED) {
        val commands: MutableList<RefreshTaxonMediaCommand> = Collections.synchronizedList(mutableListOf())
        var gate: CompletableDeferred<Unit>? = null

        suspend fun refresh(command: RefreshTaxonMediaCommand): Either<ApplicationError, TaxonMediaRefreshedEvent> {
            commands += command
            gate?.await()
            return Either.Right(TaxonMediaRefreshedEvent(command.taxonId, outcome))
        }
    }

    @Test
    fun `each fill is one job pass`() {
      runBlocking {
          val observations = ObservationRecorder().also { it.install() }
          try {
              val recorder = Recorder()
              MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
                  scheduler.request(listOf("1", "2")).values.forEach { it.await() }
              }
              withTimeout(5_000) { while (observations.stopped(ObservationNames.JOB).size < 2) delay(5) }

              val passes = observations.stopped(ObservationNames.JOB)
              assertThat(passes.map { it.labels[ObservationNames.JOB_KEY] }).containsExactly("media-fill", "media-fill")
              assertThat(passes.map { it.labels[ObservationNames.OUTCOME_KEY] }).containsExactly("success", "success")
          } finally {
              observations.uninstall()
          }
      }
    }

    @Test
    fun `ten requests for one taxon run a single fill`() {
      runBlocking {
          val recorder = Recorder().apply { gate = CompletableDeferred() }
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              val tickets = (1..10).map { scheduler.request(listOf("42")).getValue("42") }
              assertThat(tickets.distinct()).hasSize(1)
              recorder.gate!!.complete(Unit)
              assertThat(tickets.first().await()).isEqualTo(MediaFillResult.Filled(RefreshOutcome.REFRESHED))
              assertThat(recorder.commands).hasSize(1)
          }
      }
    }

    @Test
    fun `the fill is never forced and asks for the configured target`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.request(listOf("7")).getValue("7").await()
              val command = recorder.commands.single()
              assertThat(command.force).isFalse()
              assertThat(command.fetchTarget).isEqualTo(20)
              assertThat(command.fetchPages).isEqualTo(2)
              assertThat(command.maxNewObservations).isEqualTo(20)
          }
      }
    }

    @Test
    fun `a full queue skips at once`() {
      runBlocking {
          val recorder = Recorder().apply { gate = CompletableDeferred() }
          MediaFillScheduler(recorder::refresh, settings(maxQueue = 2)).use { scheduler ->
              val tickets = scheduler.request(listOf("1", "2", "3"))
              assertThat(tickets.getValue("3").isCompleted).isTrue()
              assertThat(tickets.getValue("3").await()).isInstanceOf(MediaFillResult.Skipped::class)
              recorder.gate!!.complete(Unit)
              tickets.values.forEach { it.await() }
          }
      }
    }

    @Test
    fun `three failures in a row open the breaker until the cooldown ends, and a success closes it`() {
      runBlocking {
          var now = 0L
          val recorder = Recorder(outcome = RefreshOutcome.FAILED)
          MediaFillScheduler(recorder::refresh, settings(), now = { now }).use { scheduler ->
              listOf("1", "2", "3").forEach { scheduler.request(listOf(it)).getValue(it).await() }

              val skipped = scheduler.request(listOf("4")).getValue("4").await()
              assertThat(skipped).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(recorder.commands).hasSize(3)

              now += 60_000
              recorder.outcome = RefreshOutcome.REFRESHED
              assertThat(scheduler.request(listOf("5")).getValue("5").await()).isEqualTo(MediaFillResult.Filled(RefreshOutcome.REFRESHED))

              recorder.outcome = RefreshOutcome.FAILED
              listOf("6", "7").forEach { scheduler.request(listOf(it)).getValue(it).await() }
              assertThat(scheduler.request(listOf("8")).getValue("8").await()).isInstanceOf(MediaFillResult.Failed::class)
          }
      }
    }

    @Test
    fun `a caller that stops waiting does not cancel the fill`() {
      runBlocking {
          val recorder = Recorder().apply { gate = CompletableDeferred() }
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              val ticket = scheduler.request(listOf("9")).getValue("9")
              assertThat(withTimeoutOrNull(50) { ticket.await() }).isEqualTo(null)
              assertThat(ticket.isCancelled).isFalse()
              recorder.gate!!.complete(Unit)
              assertThat(ticket.await()).isEqualTo(MediaFillResult.Filled(RefreshOutcome.REFRESHED))
          }
      }
    }

    @Test
    fun `an exception becomes a failure instead of escaping`() {
      runBlocking {
          val throwing: suspend (RefreshTaxonMediaCommand) -> Either<ApplicationError, TaxonMediaRefreshedEvent> = { error("boom") }
          MediaFillScheduler(throwing, settings()).use { scheduler ->
              assertThat(scheduler.request(listOf("1")).getValue("1").await()).isEqualTo(MediaFillResult.Failed("boom"))
          }
      }
    }

    @Test
    fun `disabled fills are skipped without calling the refresh`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(enabled = false)).use { scheduler ->
              assertThat(scheduler.request(listOf("1")).getValue("1").await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(recorder.commands).hasSize(0)
          }
      }
    }

    @Test
    fun `the newest search goes first, in the order of its page`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val first = scheduler.search("1", "2", by = "alice")
              val second = scheduler.search("3", "4", by = "bob")

              assertThat(recorder.releaseAndAwait(first, second)).containsExactly("3", "4", "1", "2")
          }
      }
    }

    @Test
    fun `a new search of a user replaces what only that user waits for`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val old = scheduler.search("1", "2", "3", by = "alice")
              val other = scheduler.search("2", by = "bob")
              val new = scheduler.search("3", "4", by = "alice")

              assertThat(old.getValue("1").await()).isEqualTo(MediaFillResult.Skipped("superseded"))
              assertThat(scheduler.isInFlight("1")).isFalse()
              assertThat(scheduler.isInFlight("2")).isTrue()
              assertThat(new.getValue("3")).isEqualTo(old.getValue("3"))
              assertThat(recorder.releaseAndAwait(other, new)).containsExactly("3", "4", "2")
          }
      }
    }

    @Test
    fun `an empty search page still drops what the user waited for`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val old = scheduler.search("1")

              scheduler.search()

              assertThat(old.getValue("1").await()).isEqualTo(MediaFillResult.Skipped("superseded"))
          }
      }
    }

    @Test
    fun `a full search queue evicts the oldest waiting taxa, then the end of the page`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(searchMaxQueue = 2)).use { scheduler ->
              scheduler.occupy(recorder)
              val old = scheduler.search("1", "2", by = "alice")
              val new = scheduler.search("3", "4", "5", by = "bob")

              assertThat(old.getValue("1").await()).isEqualTo(MediaFillResult.Skipped("evicted"))
              assertThat(old.getValue("2").await()).isEqualTo(MediaFillResult.Skipped("evicted"))
              assertThat(new.getValue("5").await()).isEqualTo(MediaFillResult.Skipped("evicted"))
              assertThat(recorder.releaseAndAwait(new)).containsExactly("3", "4")
          }
      }
    }

    @Test
    fun `a waiting detail passes after three search fills in a row`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val detail = scheduler.request(listOf("d1", "d2"))
              val search = scheduler.search("1", "2", "3", "4", "5")

              assertThat(recorder.releaseAndAwait(detail, search)).containsExactly("1", "2", "3", "d1", "4", "5", "d2")
          }
      }
    }

    @Test
    fun `a taxon asked by both lanes is filled once, as for a detail`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val detail = scheduler.request(listOf("1"))
              val search = scheduler.search("1", "2")

              assertThat(search.getValue("1")).isEqualTo(detail.getValue("1"))
              assertThat(recorder.releaseAndAwait(detail, search)).containsExactly("1", "2")
              assertThat(recorder.commands.associate { it.taxonId to it.fetchPages }.filterKeys { it != "blocker" })
                  .isEqualTo(mapOf("1" to 2, "2" to 1))
          }
      }
    }

    @Test
    fun `a taxon a detail waits for survives the replacement of the search`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.occupy(recorder)
              val search = scheduler.search("1")
              val detail = scheduler.request(listOf("1"))

              scheduler.search("2")

              assertThat(search.getValue("1").isCompleted).isFalse()
              assertThat(recorder.releaseAndAwait(detail)).contains("1")
          }
      }
    }

    @Test
    fun `the breaker is shared by both lanes`() {
      runBlocking {
          val recorder = Recorder(outcome = RefreshOutcome.FAILED)
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.search("1", "2", "3").values.forEach { it.await() }

              assertThat(scheduler.request(listOf("4")).getValue("4").await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(scheduler.search("5").getValue("5").await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(recorder.commands).hasSize(3)
          }
      }
    }

    @Test
    fun `a disabled detail lane leaves the search lane working`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(enabled = false)).use { scheduler ->
              assertThat(scheduler.search("1").getValue("1").await()).isEqualTo(MediaFillResult.Filled(RefreshOutcome.REFRESHED))
              assertThat(recorder.commands.single().fetchPages).isEqualTo(1)
          }
      }
    }

    @Test
    fun `a disabled search lane skips without calling the refresh`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(searchEnabled = false)).use { scheduler ->
              assertThat(scheduler.search("1").getValue("1").await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(recorder.commands).hasSize(0)
          }
      }
    }

    @Test
    fun `the photos of a taxon are filled as for a detail while the detail lane is off`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(enabled = false)).use { scheduler ->
              val result = scheduler.request(listOf("1"), FillLane.Photos).getValue("1").await()

              assertThat(result).isEqualTo(MediaFillResult.Filled(RefreshOutcome.REFRESHED))
              val command = recorder.commands.single()
              assertThat(command.force).isFalse()
              assertThat(command.fetchTarget).isEqualTo(20)
              assertThat(command.fetchPages).isEqualTo(2)
              assertThat(command.maxNewObservations).isEqualTo(20)
              assertThat(scheduler.request(listOf("2")).getValue("2").await()).isInstanceOf(MediaFillResult.Skipped::class)
          }
      }
    }

    @Test
    fun `photos fills turned off are skipped without calling the refresh`() {
      runBlocking {
          val recorder = Recorder()
          MediaFillScheduler(recorder::refresh, settings(photosEnabled = false)).use { scheduler ->
              val ticket = scheduler.request(listOf("1"), FillLane.Photos).getValue("1")

              assertThat(ticket.isCompleted).isTrue()
              assertThat(ticket.await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(recorder.commands).hasSize(0)
          }
      }
    }

    @Test
    fun `the photos share the queue of the detail, its bound and its tickets`() {
      runBlocking {
          val recorder = Recorder().apply { gate = CompletableDeferred() }
          MediaFillScheduler(recorder::refresh, settings(maxQueue = 2)).use { scheduler ->
              val detail = scheduler.request(listOf("1"))
              val photos = scheduler.request(listOf("1", "2", "3"), FillLane.Photos)

              assertThat(photos.getValue("1") === detail.getValue("1")).isTrue()
              assertThat(photos.getValue("2").isCompleted).isFalse()
              assertThat(scheduler.isInFlight("2")).isTrue()
              assertThat(photos.getValue("3").isCompleted).isTrue()
              assertThat(photos.getValue("3").await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(scheduler.isInFlight("3")).isFalse()
              recorder.gate!!.complete(Unit)
              photos.values.forEach { it.await() }
              assertThat(recorder.commands.map { it.taxonId }).containsExactly("1", "2")
          }
      }
    }

    @Test
    fun `paused fills skip the photos at once`() {
      runBlocking {
          val recorder = Recorder(outcome = RefreshOutcome.FAILED)
          MediaFillScheduler(recorder::refresh, settings()).use { scheduler ->
              scheduler.search("1", "2", "3").values.forEach { it.await() }

              val ticket = scheduler.request(listOf("4"), FillLane.Photos).getValue("4")

              assertThat(ticket.isCompleted).isTrue()
              assertThat(ticket.await()).isInstanceOf(MediaFillResult.Skipped::class)
              assertThat(scheduler.isInFlight("4")).isFalse()
              assertThat(recorder.commands).hasSize(3)
          }
      }
    }
}
