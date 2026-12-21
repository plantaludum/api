package org.plantaludum.base.observation.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import java.time.LocalDate

class DrawPhotosForTaxaUseCaseTest {

  private fun observation(id: Long, taxonId: String, license: LicenseType = LicenseType.CC_BY): Observation = either {
    CachedObservation.of(
      id = id, taxonId = taxonId, gbifRef = GbifReference.of(gbifId = 7000 + id, institutionCode = "iNaturalist"),
      eventDate = LocalDate.of(2021, 5, 21), location = Location(countryCode = "FR"),
      media = listOf(
        MediaItem.of(
          id = id * 10, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id.jpg",
          license = License(type = license, rightsHolder = "Alex"),
        ),
      ),
    )
  }.getOrNull()!!

  private fun run(store: FakeObservationStore, query: DrawPhotosForTaxaQuery) =
    runBlocking { DrawPhotosForTaxaUseCase(store).execute(query).getOrNull()!!.byTaxon }

  @Test
  fun `each photo carries the id of its observation, its url, its credit and its licence`() {
    val store = FakeObservationStore().apply { seed(observation(7, "1", LicenseType.CC_BY_NC)) }

    val photo = run(store, DrawPhotosForTaxaQuery(listOf("1"), perTaxon = 6)).getValue("1").single()

    assertThat(photo.id).isEqualTo(7L)
    assertThat(photo.image.url).isEqualTo("https://example.org/7.jpg")
    assertThat(photo.image.licenseType).isEqualTo("CC_BY_NC")
    assertThat(photo.image.rightsHolder).isEqualTo("Alex")
    assertThat(photo.image.attributionText.contains("Alex")).isEqualTo(true)
  }

  @Test
  fun `every requested taxon has an entry, empty without a displayable photo`() {
    val store = FakeObservationStore().apply {
      seed(observation(1, "1"))
      seed(observation(2, "2", LicenseType.ALL_RIGHTS_RESERVED))
    }

    val photos = run(store, DrawPhotosForTaxaQuery(listOf("1", "2", "3", "1"), perTaxon = 6))

    assertThat(photos.keys.toList()).containsExactly("1", "2", "3")
    assertThat(photos.getValue("1").map { it.id }).containsExactly(1L)
    assertThat(photos.getValue("2")).isEmpty()
    assertThat(photos.getValue("3")).isEmpty()
  }

  @Test
  fun `seen photos come last, and the seen photos of a taxon that is not requested are ignored`() {
    val store = FakeObservationStore().apply { listOf(1L, 2L, 3L).forEach { seed(observation(it, "1")) } }

    val photos = run(store, DrawPhotosForTaxaQuery(listOf("1"), perTaxon = 3, seen = mapOf("1" to listOf(2L, 1L), "9" to listOf(3L))))

    assertThat(photos.getValue("1").map { it.id }).containsExactly(3L, 2L, 1L)
  }

  @Test
  fun `the draw never writes the cache`() {
    val store = FakeObservationStore().apply { seed(observation(1, "1")) }

    run(store, DrawPhotosForTaxaQuery(listOf("1"), perTaxon = 6))

    assertThat(store.refreshAllCalls).isEqualTo(0)
  }
}
