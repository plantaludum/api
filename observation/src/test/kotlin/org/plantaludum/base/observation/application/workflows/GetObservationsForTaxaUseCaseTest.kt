package org.plantaludum.base.observation.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.enrichment.RefreshOutcome
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

class GetObservationsForTaxaUseCaseTest {

  private fun observation(id: Long, taxonId: String) = either {
    CachedObservation.of(
      id = id, taxonId = taxonId, gbifRef = GbifReference.of(gbifId = 5000 + id, institutionCode = "iNaturalist", sourceUrl = "https://example.org/o/$id"),
      eventDate = LocalDate.of(2021, 5, 21), location = Location(countryCode = "ES", locality = "Madrid"), eventTime = LocalTime.of(10, 59, 13),
      media = listOf(MediaItem.of(id = id * 10, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id.jpg", license = License(type = LicenseType.CC_BY_NC, rightsHolder = "Alex"))),
    )
  }.getOrNull()!!

  /**
   * Fill tickets under test control: [autoFill] fills the store at once with [fillWith], else
   * the ticket stays open until [complete].
   */
  private class FakeFill(
    private val store: FakeObservationStore,
    private val fillWith: Map<String, List<Observation>> = emptyMap(),
    private val autoFill: Boolean = true,
    private val result: MediaFillResult = MediaFillResult.Filled(RefreshOutcome.REFRESHED),
  ) : MediaFillPort {
    val requested = mutableListOf<String>()
    val lanes = mutableListOf<FillLane>()
    private val open = mutableMapOf<String, CompletableDeferred<MediaFillResult>>()

    override fun request(taxonIds: List<String>, lane: FillLane): Map<String, Deferred<MediaFillResult>> {
      lanes += lane
      return taxonIds.associateWith { taxonId ->
        requested += taxonId
        open.getOrPut(taxonId) {
          CompletableDeferred<MediaFillResult>().also { if (autoFill) { fill(taxonId); it.complete(result) } }
        }
      }
    }

    override fun isInFlight(taxonId: String): Boolean = open[taxonId]?.isCompleted == false

    fun complete(taxonId: String) {
      fill(taxonId)
      open.getValue(taxonId).complete(result)
    }

    private fun fill(taxonId: String) = fillWith[taxonId].orEmpty().forEach(store::seed)
  }

  private fun useCase(store: FakeObservationStore, fill: MediaFillPort, enabled: Boolean = true, waitBudget: Duration = Duration.ofMillis(200)) =
    GetObservationsForTaxaUseCase(store, fill, GetObservationsForTaxaUseCase.Settings(enabled, topUpBelow = 1, maxTaxaPerRequest = 10, waitBudget = waitBudget))

  private fun run(useCase: GetObservationsForTaxaUseCase, query: GetObservationsForTaxaQuery) =
    runBlocking { useCase.execute(query).getOrNull()!!.byTaxon }

  @Test
  fun `a warm taxon is READY with at most three observations and no fill`() {
    val store = FakeObservationStore().apply { (1L..5L).forEach { seed(observation(it, "1")) } }
    val fill = FakeFill(store)

    val result = run(useCase(store, fill), GetObservationsForTaxaQuery(listOf("1"), fetchableTaxonIds = setOf("1")))

    assertThat(result.getValue("1").status).isEqualTo(ObservationsAvailability.READY)
    assertThat(result.getValue("1").observations.map { it.id }).containsExactly(1L, 2L, 3L)
    assertThat(fill.requested).hasSize(0)
    assertThat(store.findDisplayCandidatesCalls).isEqualTo(1)
  }

  @Test
  fun `the served observation carries its detail and one image, never a source url`() {
    val store = FakeObservationStore().apply { seed(observation(1, "1")) }
    val dto = run(useCase(store, FakeFill(store)), GetObservationsForTaxaQuery(listOf("1"))).getValue("1").observations.single()

    assertThat(dto.eventDate).isEqualTo("2021-05-21")
    assertThat(dto.eventTime).isEqualTo("10:59:13")
    assertThat(dto.countryCode).isEqualTo("ES")
    assertThat(dto.locality).isEqualTo("Madrid")
    assertThat(dto.institutionCode).isEqualTo("iNaturalist")
    assertThat(dto.image.url).isEqualTo("https://example.org/1.jpg")
    assertThat(dto.image.rightsHolder).isEqualTo("Alex")
    assertThat(dto::class.members.map { it.name }.filter { it.contains("source", ignoreCase = true) }).hasSize(0)
  }

  @Test
  fun `a cold taxon filled within the budget is READY in the same answer`() {
    val store = FakeObservationStore()
    val fill = FakeFill(store, fillWith = mapOf("2" to listOf(observation(21, "2"), observation(22, "2"))))

    val result = run(useCase(store, fill), GetObservationsForTaxaQuery(listOf("2"), fetchableTaxonIds = setOf("2")))

    assertThat(result.getValue("2").status).isEqualTo(ObservationsAvailability.READY)
    assertThat(result.getValue("2").observations.map { it.id }).containsExactly(21L, 22L)
    assertThat(fill.lanes).containsExactly(FillLane.Detail)
  }

  @Test
  fun `a fill past the budget is PENDING, then READY on the next read without a new fill`() {
    val store = FakeObservationStore()
    val fill = FakeFill(store, fillWith = mapOf("2" to listOf(observation(21, "2"))), autoFill = false)
    val useCase = useCase(store, fill, waitBudget = Duration.ofMillis(20))
    val query = GetObservationsForTaxaQuery(listOf("2"), fetchableTaxonIds = setOf("2"))

    assertThat(run(useCase, query).getValue("2").status).isEqualTo(ObservationsAvailability.PENDING)
    fill.complete("2")
    val second = run(useCase, query).getValue("2")
    assertThat(second.status).isEqualTo(ObservationsAvailability.READY)
    assertThat(fill.requested).containsExactly("2")
  }

  @Test
  fun `a fill that finds nothing leaves the taxon UNAVAILABLE`() {
    val store = FakeObservationStore()
    val fill = FakeFill(store, result = MediaFillResult.Filled(RefreshOutcome.SKIPPED_RECENT_ATTEMPT))

    val result = run(useCase(store, fill), GetObservationsForTaxaQuery(listOf("3"), fetchableTaxonIds = setOf("3")))

    assertThat(result.getValue("3").status).isEqualTo(ObservationsAvailability.UNAVAILABLE)
    assertThat(result.getValue("3").observations).hasSize(0)
  }

  @Test
  fun `a taxon that is not fetchable is never filled`() {
    val store = FakeObservationStore()
    val fill = FakeFill(store)

    val result = run(useCase(store, fill), GetObservationsForTaxaQuery(listOf("1", "2", "3", "4")))

    assertThat(fill.requested).hasSize(0)
    result.values.forEach { assertThat(it.status).isEqualTo(ObservationsAvailability.UNAVAILABLE) }
  }

  @Test
  fun `taxa past the per-request limit are PENDING without a fill`() {
    val store = FakeObservationStore()
    val fill = FakeFill(store)
    val taxa = (1..12).map { "$it" }

    val result = run(useCase(store, fill), GetObservationsForTaxaQuery(taxa, fetchableTaxonIds = taxa.toSet()))

    assertThat(fill.requested).isEqualTo((1..10).map { "$it" })
    assertThat(result.getValue("11").status).isEqualTo(ObservationsAvailability.PENDING)
    assertThat(result.getValue("12").status).isEqualTo(ObservationsAvailability.PENDING)
    assertThat(result.getValue("1").status).isEqualTo(ObservationsAvailability.UNAVAILABLE)
  }

  @Test
  fun `disabled read-through serves the cache only`() {
    val store = FakeObservationStore().apply { seed(observation(1, "1")) }
    val fill = FakeFill(store)

    val result = run(useCase(store, fill, enabled = false), GetObservationsForTaxaQuery(listOf("1", "2"), fetchableTaxonIds = setOf("1", "2")))

    assertThat(fill.requested).hasSize(0)
    assertThat(result.getValue("1").status).isEqualTo(ObservationsAvailability.READY)
    assertThat(result.getValue("2").status).isEqualTo(ObservationsAvailability.UNAVAILABLE)
  }

  @Test
  fun `every requested taxon has one entry, pinned observations first`() {
    val store = FakeObservationStore().apply { (1L..4L).forEach { seed(observation(it, "1")) } }

    val result = run(useCase(store, FakeFill(store)), GetObservationsForTaxaQuery(listOf("1", "1", "99"), pinned = mapOf("1" to listOf(4L))))

    assertThat(result.keys.toList()).containsExactly("1", "99")
    assertThat(result.getValue("1").observations.map { it.id }).containsExactly(4L, 1L, 2L)
    assertThat(result["99"]?.observations?.firstOrNull()).isNull()
  }
}
