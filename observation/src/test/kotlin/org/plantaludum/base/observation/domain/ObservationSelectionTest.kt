package org.plantaludum.base.observation.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ObservationSelectionTest {

  private fun image(id: Long, licence: LicenseType = LicenseType.CC_BY, taxonId: String = "1") = either {
    MediaItem.of(id = id, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id.jpg", license = License(type = licence))
  }.getOrNull()!!

  private fun observation(id: Long, taxonId: String = "1", media: List<MediaItem> = listOf(image(id * 10, taxonId = taxonId))) = either {
    CachedObservation.of(
      id = id, taxonId = taxonId, gbifRef = GbifReference.of(gbifId = 1000 + id), eventDate = LocalDate.of(2024, 5, 1),
      location = Location(), identification = Identification(), media = media,
    )
  }.getOrNull()!!

  private fun ids(selection: List<Observation>) = selection.map { it.id.value }

  @Test
  fun `cached observations come by ascending id, capped`() {
    val cached = listOf(observation(5), observation(2), observation(9), observation(1))
    assertThat(ids(selectForDisplay("1", emptyList(), emptyMap(), cached, 3))).containsExactly(1L, 2L, 5L)
  }

  @Test
  fun `pinned observations come first in the author's order, without duplicates`() {
    val cached = listOf(observation(1), observation(2), observation(3), observation(4))
    val byId = cached.associateBy { it.id.value }
    assertThat(ids(selectForDisplay("1", listOf(4L, 2L), byId, cached, 3))).containsExactly(4L, 2L, 1L)
  }

  @Test
  fun `a pinned id that is unknown, of another taxon or without a displayable image is left out`() {
    val otherTaxon = observation(7, taxonId = "2")
    val locked = observation(8, media = listOf(image(80, LicenseType.ALL_RIGHTS_RESERVED)))
    val byId = listOf(otherTaxon, locked).associateBy { it.id.value }
    val cached = listOf(observation(1), locked)
    assertThat(ids(selectForDisplay("1", listOf(99L, 7L, 8L), byId, cached, 3))).containsExactly(1L)
  }

  @Test
  fun `a zero limit selects nothing`() {
    assertThat(selectForDisplay("1", emptyList(), emptyMap(), listOf(observation(1)), 0)).isEqualTo(emptyList())
  }

  @Test
  fun `the image shown is the first displayable one by media id`() {
    val obs = observation(1, media = listOf(image(30), image(20, LicenseType.ALL_RIGHTS_RESERVED), image(25)))
    assertThat(obs.displayImage()?.id).isEqualTo(25L)
    assertThat(observation(2, media = listOf(image(5, LicenseType.ALL_RIGHTS_RESERVED))).displayImage()).isNull()
  }
}
