package org.plantaludum.base.taxon.adapter.out.async

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameRefreshedEvent
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis

class VernacularNameTopUpAdapterTest {

  private fun event(taxonId: Long) = TaxonVernacularNameRefreshedEvent(
    taxonId = taxonId,
    vernacularName = null,
    outcome = RefreshOutcome.SKIPPED_RECENT_ATTEMPT,
  )

  private suspend fun awaitUntil(timeoutMs: Long = 2_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < deadline) delay(5)
    check(condition()) { "condition not met within ${timeoutMs}ms" }
  }

  @Test
  fun `schedules at most maxTaxa refreshes per request and returns immediately`() {
    runBlocking {
      val started = AtomicInteger()
      val gate = CompletableDeferred<Unit>()
      val adapter = VernacularNameTopUpAdapter(
        refresh = { id ->
          started.incrementAndGet()
          gate.await()
          Either.Right(event(id))
        },
        enabled = true,
        maxTaxa = 3,
      )

      val elapsed = measureTimeMillis { adapter.requestRefresh((1L..20L).toList()) }

      assertThat(elapsed).isLessThan(200L)
      awaitUntil { started.get() >= 2 }
      gate.complete(Unit)
      awaitUntil { started.get() == 3 }
      delay(100)
      assertThat(started.get()).isEqualTo(3)
      adapter.close()
    }
  }

  @Test
  fun `coalesces concurrent requests for the same taxon (single-flight)`() {
    runBlocking {
      val calls = AtomicInteger()
      val gate = CompletableDeferred<Unit>()
      val adapter = VernacularNameTopUpAdapter(
        refresh = { id ->
          calls.incrementAndGet()
          gate.await()
          Either.Right(event(id))
        },
        enabled = true,
        maxTaxa = 3,
      )

      adapter.requestRefresh(listOf(42L))
      adapter.requestRefresh(listOf(42L))
      awaitUntil { calls.get() == 1 }
      delay(100)

      assertThat(calls.get()).isEqualTo(1)
      gate.complete(Unit)
      adapter.close()
    }
  }

  @Test
  fun `disabled top-up schedules nothing`() {
    runBlocking {
      val calls = AtomicInteger()
      val adapter = VernacularNameTopUpAdapter(
        refresh = { id -> calls.incrementAndGet(); Either.Right(event(id)) },
        enabled = false,
        maxTaxa = 3,
      )

      adapter.requestRefresh(listOf(1L, 2L, 3L))
      delay(100)

      assertThat(calls.get()).isEqualTo(0)
      adapter.close()
    }
  }

  @Test
  fun `a failing refresh is swallowed and does not prevent the next one`() {
    runBlocking {
      val calls = AtomicInteger()
      val adapter = VernacularNameTopUpAdapter(
        refresh = { id ->
          calls.incrementAndGet()
          if (id == 1L) Either.Left(ApplicationError.Unexpected(message = "boom")) else Either.Right(event(id))
        },
        enabled = true,
        maxTaxa = 3,
      )

      val elapsed = measureTimeMillis { adapter.requestRefresh(listOf(1L, 2L)) }

      assertThat(elapsed).isLessThan(200L)
      awaitUntil { calls.get() == 2 }
      adapter.close()
    }
  }
}
