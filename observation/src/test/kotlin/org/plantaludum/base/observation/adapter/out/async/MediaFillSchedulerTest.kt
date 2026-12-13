package org.plantaludum.base.observation.adapter.out.async

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonMediaRefreshedEvent
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import java.time.Duration
import java.util.Collections

class MediaFillSchedulerTest {

    private fun settings(
        enabled: Boolean = true,
        maxQueue: Int = 50,
        breakerFailures: Int = 3,
        breakerCooldown: Duration = Duration.ofSeconds(60),
    ) = MediaFillScheduler.Settings(
        enabled = enabled, fetchTarget = 20, fetchPages = 2, maxQueue = maxQueue,
        breakerFailures = breakerFailures, breakerCooldown = breakerCooldown,
    )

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
}
