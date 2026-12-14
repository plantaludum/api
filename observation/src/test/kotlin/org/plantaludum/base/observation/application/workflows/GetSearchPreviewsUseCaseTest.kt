package org.plantaludum.base.observation.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.PENDING
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.READY
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.UNAVAILABLE
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class GetSearchPreviewsUseCaseTest {

  private val now = Instant.parse("2026-12-14T10:00:00Z")
  private val store = FakeObservationStore().apply { seed(observationWithImage(1, "WARM")) }
  private val state = FakeMediaRefreshStatePort()

  private fun run(queue: FakeFillQueue, vararg taxonIds: String, enabled: Boolean = true) = runBlocking {
    val useCase = GetSearchPreviewsUseCase(
      store, state, queue,
      GetSearchPreviewsUseCase.Settings(enabled, guardTtl = Duration.ofDays(30), failedRetryTtl = Duration.ofHours(1)),
      Clock.fixed(now, ZoneOffset.UTC),
    )
    // The tickets of the fake never complete, so waiting for one would time out.
    withTimeout(1_000) { useCase.execute(GetSearchPreviewsQuery(taxonIds.toList(), "alice")) }.getOrNull()!!.byTaxon
  }

  @Test
  fun `a cached image is READY and a cold taxon is queued as PENDING without waiting`() {
    val queue = FakeFillQueue()

    val previews = run(queue, "WARM", "CQLD")

    assertThat(previews.getValue("WARM").status).isEqualTo(READY)
    assertThat(previews.getValue("WARM").media?.url).isEqualTo("https://example.org/1.jpg")
    assertThat(previews.getValue("CQLD").status).isEqualTo(PENDING)
    assertThat(previews.getValue("CQLD").media).isNull()
    assertThat(queue.requests).containsExactly(listOf("CQLD") to FillLane.Search("alice"))
  }

  @Test
  fun `a recent attempt keeps a taxon UNAVAILABLE and out of the queue, read in one query`() {
    state.set("EMPTY", RefreshAttempt(now.minus(Duration.ofDays(2)), RefreshOutcome.NOTHING_AT_SOURCE))
    state.set("FA1L", RefreshAttempt(now.minus(Duration.ofHours(2)), RefreshOutcome.FAILED))
    val queue = FakeFillQueue()

    val previews = run(queue, "EMPTY", "FA1L")

    assertThat(previews.getValue("EMPTY").status).isEqualTo(UNAVAILABLE)
    assertThat(previews.getValue("FA1L").status).isEqualTo(PENDING)
    assertThat(queue.requests.single().first).containsExactly("FA1L")
    assertThat(state.bulkReads).containsExactly(listOf("EMPTY", "FA1L"))
  }

  @Test
  fun `a refused taxon is UNAVAILABLE`() {
    val previews = run(FakeFillQueue(refused = setOf("CQLD")), "CQLD")

    assertThat(previews.getValue("CQLD").status).isEqualTo(UNAVAILABLE)
  }

  @Test
  fun `with search fills off nothing is queued`() {
    val queue = FakeFillQueue()

    val previews = run(queue, "WARM", "CQLD", enabled = false)

    assertThat(previews.getValue("WARM").status).isEqualTo(READY)
    assertThat(previews.getValue("CQLD").status).isEqualTo(UNAVAILABLE)
    assertThat(queue.requests).isEmpty()
  }

  @Test
  fun `a page with nothing to fill still tells the queue`() {
    val queue = FakeFillQueue()

    run(queue, "WARM")

    assertThat(queue.requests).containsExactly(emptyList<String>() to FillLane.Search("alice"))
  }
}
