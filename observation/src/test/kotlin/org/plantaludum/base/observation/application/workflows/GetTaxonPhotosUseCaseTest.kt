package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosQuery
import org.plantaludum.base.observation.application.port.`in`.TaxonPhotoPageDtoOut
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * The waits run on the virtual time of `runTest`: `currentTime` is the time the read took, and a
 * fetch ticket that the test never completes stands for a slow GBIF.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GetTaxonPhotosUseCaseTest {

  private val now = Instant.parse("2026-12-31T10:00:00Z")
  private val store = FakeObservationStore()
  private val state = FakeMediaRefreshStatePort()
  private val fetch = FakeFetch()
  private val taxa = FakeTaxonResolutionPort(mapOf(SPECIES to SPECIES, "VARIETY" to SPECIES, "GENUS" to null))

  /** Tickets stay open until [complete], which stores [photos] first; [full] refuses every request at once. */
  private inner class FakeFetch(var full: Boolean = false) : MediaFillPort {
    val requests = mutableListOf<Pair<List<String>, FillLane>>()
    val tickets = mutableMapOf<String, CompletableDeferred<MediaFillResult>>()

    override fun request(taxonIds: List<String>, lane: FillLane): Map<String, Deferred<MediaFillResult>> {
      requests += taxonIds to lane
      return taxonIds.associateWith {
        if (full) CompletableDeferred(MediaFillResult.Skipped("fill queue full")) else tickets.getOrPut(it) { CompletableDeferred() }
      }
    }

    override fun isInFlight(taxonId: String): Boolean = tickets[taxonId]?.isCompleted == false

    fun complete(
      taxonId: String,
      photos: List<Observation> = emptyList(),
      result: MediaFillResult = MediaFillResult.Filled(RefreshOutcome.REFRESHED),
      outcome: RefreshOutcome = RefreshOutcome.REFRESHED,
    ) {
      photos.forEach(store::seed)
      state.set(taxonId, RefreshAttempt(now, outcome))
      tickets.remove(taxonId)!!.complete(result)
    }
  }

  private fun photo(id: Long, taxonId: String = SPECIES, date: LocalDate = LocalDate.of(2024, 1, 1).plusDays(id)) = either {
    CachedObservation.of(
      id = id, taxonId = taxonId, speciesTaxonId = SPECIES,
      gbifRef = GbifReference.of(gbifId = 9000 + id, institutionCode = "iNaturalist", sourceUrl = "https://example.org/o/$id"),
      eventDate = date, eventTime = LocalTime.of(10, 59, 13),
      location = Location(decimalLatitude = 40.4, decimalLongitude = -3.7, countryCode = "ES", locality = "Madrid"),
      media = listOf(
        MediaItem.of(id = id * 10 + 2, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id-b.jpg", license = License(type = LicenseType.CC0, rightsHolder = "Sam")),
        MediaItem.of(id = id * 10 + 1, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id-a.jpg", license = License(type = LicenseType.CC_BY_NC, rightsHolder = "Alex")),
        MediaItem.of(id = id * 10, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id-reserved.jpg", license = License(type = LicenseType.ALL_RIGHTS_RESERVED)),
      ),
    )
  }.getOrNull()!!

  private fun photos(ids: LongRange, taxonId: String = SPECIES) = ids.map { photo(it, taxonId) }

  private fun useCase(enabled: Boolean = true, resolution: FakeTaxonResolutionPort = taxa, refreshState: MediaRefreshStatePort = state) =
    GetTaxonPhotosUseCase(
      store, resolution, refreshState, fetch,
      GetTaxonPhotosUseCase.Settings(
        enabled = enabled, topUpBelow = 20, waitBudget = Duration.ofSeconds(4),
        guardTtl = Duration.ofDays(30), failedRetryTtl = Duration.ofHours(1),
      ),
      Clock.fixed(now, ZoneOffset.UTC),
    )

  private suspend fun read(
    taxonId: String = SPECIES,
    page: Int = 0,
    size: Int = 20,
    useCase: GetTaxonPhotosUseCase = useCase(),
  ): TaxonPhotoPageDtoOut = useCase.getTaxonPhotos(GetTaxonPhotosQuery(taxonId, PageQuery(page, size))).getOrNull()!!.photos

  private fun fetchedYesterday(outcome: RefreshOutcome) = state.set(SPECIES, RefreshAttempt(now.minus(Duration.ofDays(1)), outcome))

  // Photos of a taxon, their content, their pagination and order

  @Test
  fun `stored photos are served with their total, one item per observation, without a fetch above the threshold`() = runTest {
    photos(1L..45L).forEach(store::seed)

    val page = read()

    assertThat(page.items.map { it.id }).isEqualTo((45L downTo 26L).toList())
    assertThat(page.page).isEqualTo(0)
    assertThat(page.size).isEqualTo(20)
    assertThat(page.totalElements).isEqualTo(45L)
    assertThat(page.totalPages).isEqualTo(3)
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests).isEmpty()
    assertThat(taxa.calls).isEmpty()
    assertThat(currentTime).isEqualTo(0L)
  }

  @Test
  fun `an item holds one image, the reusable one of lowest id, and the detail of its observation, never coordinates or a source url`() = runTest {
    photos(1L..20L).forEach(store::seed)

    val item = read().items.last()

    assertThat(item.id).isEqualTo(1L)
    assertThat(item.image.url).isEqualTo("https://example.org/1-a.jpg")
    assertThat(item.image.licenseType).isEqualTo("CC_BY_NC")
    assertThat(item.image.rightsHolder).isEqualTo("Alex")
    assertThat(item.image.attributionText).isEqualTo("Alex — CC_BY_NC")
    assertThat(item.eventDate).isEqualTo("2024-01-02")
    assertThat(item.eventTime).isEqualTo("10:59:13")
    assertThat(item.countryCode).isEqualTo("ES")
    assertThat(item.locality).isEqualTo("Madrid")
    assertThat(item.institutionCode).isEqualTo("iNaturalist")
    val exposed = item::class.members.map { it.name.lowercase() }
    assertThat(exposed.filter { "source" in it || "latitude" in it || "longitude" in it }).isEmpty()
  }

  @Test
  fun `a page out of range is clamped, and a page after the last one is empty with the real total`() = runTest {
    photos(1L..45L).forEach(store::seed)

    val clamped = read(page = -3, size = 500)
    val after = read(page = 9, size = 20)

    assertThat(clamped.page).isEqualTo(0)
    assertThat(clamped.size).isEqualTo(100)
    assertThat(clamped.items.size).isEqualTo(45)
    assertThat(after.items).isEmpty()
    assertThat(after.totalElements).isEqualTo(45L)
    assertThat(read(page = 1).items.map { it.id }).isEqualTo(read(page = 1).items.map { it.id })
  }

  // Fetch asked by the photos of a taxon

  @Test
  fun `a species with 3 photos is answered without waiting for a slow fetch, which is queued`() = runTest {
    photos(1L..3L).forEach(store::seed)

    val page = read()

    assertThat(page.items.map { it.id }).containsExactly(3L, 2L, 1L)
    assertThat(page.totalElements).isEqualTo(3L)
    assertThat(page.pending).isTrue()
    assertThat(fetch.requests).containsExactly(listOf(SPECIES) to FillLane.Photos)
    assertThat(currentTime).isEqualTo(0L)
    assertThat(store.findDisplayablePageCalls).isEqualTo(1)
  }

  @Test
  fun `after the fetch succeeded the new photos are served from the storage and nothing is queued again`() = runTest {
    photos(1L..3L).forEach(store::seed)
    read()
    fetch.complete(SPECIES, photos(4L..10L))

    val page = read()

    assertThat(page.totalElements).isEqualTo(10L)
    assertThat(page.items.first().id).isEqualTo(10L)
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests.size).isEqualTo(1)
  }

  @Test
  fun `with the fetch turned off the stored photos are served and nothing is queued`() = runTest {
    photos(1L..3L).forEach(store::seed)

    val page = read(useCase = useCase(enabled = false))

    assertThat(page.items.size).isEqualTo(3)
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests).isEmpty()
    assertThat(read("EMPTY-SPECIES", useCase = useCase(enabled = false, resolution = FakeTaxonResolutionPort(mapOf("EMPTY-SPECIES" to "EMPTY-SPECIES")))).items).isEmpty()
    assertThat(fetch.requests).isEmpty()
    assertThat(currentTime).isEqualTo(0L)
  }

  // Reads that queue nothing

  @Test
  fun `a species fetched yesterday that still has 3 photos queues nothing`() = runTest {
    photos(1L..3L).forEach(store::seed)
    fetchedYesterday(RefreshOutcome.REFRESHED)

    val page = read()

    assertThat(page.items.size).isEqualTo(3)
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests).isEmpty()
  }

  @Test
  fun `a failed fetch is asked again after an hour, not before`() = runTest {
    state.set(SPECIES, RefreshAttempt(now.minus(Duration.ofMinutes(30)), RefreshOutcome.FAILED))
    assertThat(read().pending).isFalse()
    assertThat(fetch.requests).isEmpty()

    state.set(SPECIES, RefreshAttempt(now.minus(Duration.ofHours(2)), RefreshOutcome.FAILED))
    photos(1L..3L).forEach(store::seed)
    assertThat(read().pending).isTrue()
    assertThat(fetch.requests.size).isEqualTo(1)
  }

  @Test
  fun `an id that is not a registered species queues nothing and answers at once`() = runTest {
    store.seed(photo(1, taxonId = "VARIETY"))
    store.seed(photo(2, taxonId = "GENUS"))

    val unknown = read("UNKNOWN")
    val variety = read("VARIETY")
    val genus = read("GENUS")
    val lookupDown = read(useCase = useCase(resolution = FakeTaxonResolutionPort(failing = true)))

    assertThat(unknown.items).isEmpty()
    assertThat(unknown.totalElements).isEqualTo(0L)
    assertThat(unknown.pending).isFalse()
    assertThat(variety.items.map { it.id }).containsExactly(1L)
    assertThat(genus.items.map { it.id }).containsExactly(2L)
    assertThat(lookupDown.items.map { it.id }).containsExactly(2L, 1L)
    assertThat(fetch.requests).isEmpty()
    assertThat(currentTime).isEqualTo(0L)
  }

  @Test
  fun `a guard that cannot be read queues nothing and still serves the photos`() = runTest {
    photos(1L..3L).forEach(store::seed)
    val unreadable = object : MediaRefreshStatePort by state {
      override suspend fun find(taxonId: String): Either<WorkflowError, RefreshAttempt?> = Either.Left(ServerError("state down"))
    }

    val page = read(useCase = useCase(refreshState = unreadable))

    assertThat(page.items.size).isEqualTo(3)
    assertThat(fetch.requests).isEmpty()
  }

  @Test
  fun `the second page queues nothing, and says pending while a fetch of the species runs`() = runTest {
    photos(1L..3L).forEach(store::seed)

    val second = read(page = 1, size = 2)
    assertThat(second.items.map { it.id }).containsExactly(1L)
    assertThat(second.pending).isFalse()
    assertThat(fetch.requests).isEmpty()

    read()
    assertThat(read(page = 1, size = 2).pending).isTrue()
    assertThat(fetch.requests.size).isEqualTo(1)
  }

  // Wait for the first photos of a taxon, and its pending state

  @Test
  fun `a species without photos waits for a fetch that ends in time and serves its 20 photos`() = runTest {
    launch {
      delay(1_000)
      fetch.complete(SPECIES, photos(1L..20L))
    }

    val page = read()

    assertThat(currentTime).isEqualTo(1_000L)
    assertThat(page.items.size).isEqualTo(20)
    assertThat(page.totalElements).isEqualTo(20L)
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests).containsExactly(listOf(SPECIES) to FillLane.Photos)
  }

  @Test
  fun `a slow fetch is answered after 4 seconds with no item and pending, goes on, and a later read serves its photos`() = runTest {
    val page = read()

    assertThat(currentTime).isEqualTo(4_000L)
    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(0L)
    assertThat(page.pending).isTrue()
    val ticket = fetch.tickets.getValue(SPECIES)
    assertThat(ticket.isCancelled).isFalse()
    assertThat(ticket.isCompleted).isFalse()

    fetch.complete(SPECIES, photos(1L..20L))
    val later = read()

    assertThat(later.items.size).isEqualTo(20)
    assertThat(later.pending).isFalse()
    assertThat(fetch.requests.size).isEqualTo(1)
    assertThat(currentTime).isEqualTo(4_000L)
  }

  @Test
  fun `a caller that leaves during the wait does not stop the fetch`() = runTest {
    val reader = async { read() }
    advanceTimeBy(1_000)

    reader.cancelAndJoin()

    val ticket = fetch.tickets.getValue(SPECIES)
    assertThat(ticket.isCancelled).isFalse()
    fetch.complete(SPECIES, photos(1L..5L))
    assertThat(read().items.size).isEqualTo(5)
  }

  @Test
  fun `a fetch that finds nothing gives an empty page that is not pending`() = runTest {
    launch {
      delay(500)
      fetch.complete(SPECIES, result = MediaFillResult.Filled(RefreshOutcome.NOTHING_AT_SOURCE), outcome = RefreshOutcome.NOTHING_AT_SOURCE)
    }

    val page = read()

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(0L)
    assertThat(page.pending).isFalse()
    assertThat(currentTime).isEqualTo(500L)
  }

  @Test
  fun `a fetch that fails gives an empty page, not an error`() = runTest {
    launch {
      delay(500)
      fetch.complete(SPECIES, result = MediaFillResult.Failed("GBIF unavailable"), outcome = RefreshOutcome.FAILED)
    }

    val result = useCase().getTaxonPhotos(GetTaxonPhotosQuery(SPECIES))

    assertThat(result.isRight()).isTrue()
    assertThat(result.getOrNull()!!.photos.items).isEmpty()
    assertThat(result.getOrNull()!!.photos.pending).isFalse()
    assertThat(result.leftOrNull()).isNull()
  }

  @Test
  fun `a species without photos fetched yesterday is answered at once and nothing is queued`() = runTest {
    fetchedYesterday(RefreshOutcome.NOTHING_AT_SOURCE)

    val page = read()

    assertThat(page.items).isEmpty()
    assertThat(page.pending).isFalse()
    assertThat(fetch.requests).isEmpty()
    assertThat(currentTime).isEqualTo(0L)
  }

  @Test
  fun `a fetch refused by a full queue is answered at once, empty and not pending`() = runTest {
    fetch.full = true

    val page = read()

    assertThat(page.items).isEmpty()
    assertThat(page.pending).isFalse()
    assertThat(currentTime).isEqualTo(0L)
    assertThat(store.findDisplayablePageCalls).isEqualTo(1)
  }

  @Test
  fun `a second reader of a species whose fetch runs waits for the same fetch`() = runTest {
    val first = async { read() }
    runCurrent()
    val second = async { read() }
    advanceTimeBy(2_000)
    fetch.complete(SPECIES, photos(1L..20L))

    assertThat(first.await().items.size).isEqualTo(20)
    assertThat(second.await().items.size).isEqualTo(20)
    assertThat(fetch.tickets).isEmpty()
    assertThat(currentTime).isEqualTo(2_000L)
  }

  private companion object {
    const val SPECIES = "SPEC1"
  }
}
