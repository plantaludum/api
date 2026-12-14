package org.plantaludum.base.observation.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.PENDING
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.READY
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability.UNAVAILABLE
import org.plantaludum.common.application.error.ValidationApplicationError

class GetTaxaPreviewsUseCaseTest {

  private val store = FakeObservationStore().apply { seed(observationWithImage(1, "WARM")) }
  private val queue = FakeFillQueue(inFlight = setOf("QUEUE"))

  private fun run(taxonIds: List<String>) = runBlocking {
    GetTaxaPreviewsUseCase(store, queue).getTaxaPreviews(GetTaxaPreviewsQuery(taxonIds))
  }

  @Test
  fun `each distinct id gets its status, in the order of first appearance, and nothing is queued`() {
    val previews = run(listOf(" QUEUE ", "", "WARM", "UNKNW", "WARM", "  ")).getOrNull()!!.previews

    assertThat(previews.map { it.taxonId to it.previewStatus })
      .containsExactly("QUEUE" to PENDING, "WARM" to READY, "UNKNW" to UNAVAILABLE)
    assertThat(queue.requests).isEmpty()
  }

  @Test
  fun `no usable id and more than twenty distinct ids are validation errors`() {
    listOf(emptyList(), listOf(""), listOf(" "), (1..21).map { "$it" }).forEach { ids ->
      assertThat(run(ids).leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    }
  }

  @Test
  fun `the bound applies after duplicates are dropped`() {
    assertThat(run((1..19).map { "$it" } + listOf("1", "2")).isRight()).isTrue()
  }
}
