package org.plantaludum.base.observation.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContainKey
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.Identification
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import java.time.LocalDate

class GetCachedImagesForTaxaUseCaseTest {

  private fun observation(
    id: Long,
    taxonId: Long,
    license: LicenseType = LicenseType.CC_BY,
    type: MediaType = MediaType.STILL_IMAGE,
  ): Observation = either {
    CachedObservation.of(
      id = id, taxonId = taxonId, gbifRef = GbifReference.of(gbifId = 7000 + id, institutionCode = "iNaturalist"),
      eventDate = LocalDate.of(2021, 5, 21), location = Location(countryCode = "FR"),
      identification = Identification(),
      media = listOf(MediaItem.of(id = id * 10, taxonId = taxonId, type = type, url = "https://example.org/$id.jpg", license = License(type = license, rightsHolder = "Alex"))),
    )
  }.getOrNull()!!

  private fun run(store: FakeObservationStore, query: GetCachedImagesForTaxaQuery) =
    runBlocking { GetCachedImagesForTaxaUseCase(store).execute(query).getOrNull()!!.byTaxon }

  @Test
  fun `at most three images per taxon, by ascending observation id`() {
    val store = FakeObservationStore().apply { listOf(5L, 2L, 4L, 1L, 3L).forEach { seed(observation(it, 1L)) } }

    val images = run(store, GetCachedImagesForTaxaQuery(listOf(1L)))

    assertThat(images.getValue(1L).map { it.url })
      .containsExactly("https://example.org/1.jpg", "https://example.org/2.jpg", "https://example.org/3.jpg")
  }

  @Test
  fun `a taxon with fewer images gets all of them, a taxon without any is absent`() {
    val store = FakeObservationStore().apply {
      seed(observation(1, 1L))
      seed(observation(2, 2L))
      seed(observation(3, 2L))
    }

    val images = run(store, GetCachedImagesForTaxaQuery(listOf(1L, 2L, 3L)))

    assertThat(images.getValue(1L).size).isEqualTo(1)
    assertThat(images.getValue(2L).size).isEqualTo(2)
    assertThat(images).doesNotContainKey(3L)
  }

  @Test
  fun `media the app may not show are left out`() {
    val store = FakeObservationStore().apply {
      seed(observation(1, 1L, license = LicenseType.ALL_RIGHTS_RESERVED))
      seed(observation(2, 1L, type = MediaType.SOUND))
      seed(observation(3, 1L))
    }

    val images = run(store, GetCachedImagesForTaxaQuery(listOf(1L)))

    assertThat(images.getValue(1L).map { it.url }).containsExactly("https://example.org/3.jpg")
  }

  @Test
  fun `reads the cache in one batch query and never writes it`() {
    val store = FakeObservationStore().apply { seed(observation(1, 1L)); seed(observation(2, 2L)) }

    run(store, GetCachedImagesForTaxaQuery(listOf(1L, 2L)))

    assertThat(store.findByTaxonIdsCalls).isEqualTo(1)
    assertThat(store.refreshAllCalls).isEqualTo(0)
  }

  @Test
  fun `no taxon asks for nothing`() {
    val store = FakeObservationStore()

    assertThat(run(store, GetCachedImagesForTaxaQuery(emptyList()))).isEmpty()
    assertThat(store.findByTaxonIdsCalls).isEqualTo(0)
  }
}
