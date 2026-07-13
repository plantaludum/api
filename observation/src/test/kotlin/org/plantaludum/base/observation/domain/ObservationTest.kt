package org.plantaludum.base.observation.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ObservationTest {

  private fun aStillImage(
    taxonId: Long = 1L,
    allowsReuse: Boolean = true,
    licenseType: LicenseType = if (allowsReuse) LicenseType.CC_BY else LicenseType.ALL_RIGHTS_RESERVED,
  ) = either {
    MediaItem.of(
      id = 1L,
      taxonId = taxonId,
      type = MediaType.STILL_IMAGE,
      url = "https://example.org/photo.jpg",
      license = License(type = licenseType),
    )
  }.getOrNull()!!

  private fun anObservation(id: Long = 1L, taxonId: Long = 1L, media: List<MediaItem> = listOf(aStillImage(taxonId))) = either {
    CachedObservation.of(
      id = id,
      taxonId = taxonId,
      gbifRef = GbifReference.of(gbifId = 42L),
      eventDate = LocalDate.of(2024, 5, 1),
      location = Location(),
      identification = Identification(),
      media = media,
    )
  }

  @Test
  fun `builds successfully from valid value objects`() {
    val result = anObservation()
    assertThat(result.isRight()).isTrue()
  }

  @Test
  fun `propagates an invalid id as a validation error`() {
    val result = anObservation(id = -1L)
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `hasUsableMedia is false when there is no media`() {
    val observation = anObservation(media = emptyList()).getOrNull()!!
    assertThat(observation.hasUsableMedia()).isFalse()
  }

  @Test
  fun `hasUsableMedia is false when the only image is not reusable`() {
    val observation = anObservation(media = listOf(aStillImage(allowsReuse = false))).getOrNull()!!
    assertThat(observation.hasUsableMedia()).isFalse()
  }

  @Test
  fun `hasUsableMedia is true when there is a reusable image`() {
    val observation = anObservation(media = listOf(aStillImage(allowsReuse = true))).getOrNull()!!
    assertThat(observation.hasUsableMedia()).isTrue()
  }

  @Test
  fun `hasUsableMedia is true when the image licence is unknown`() {
    val observation = anObservation(media = listOf(aStillImage(licenseType = LicenseType.UNKNOWN))).getOrNull()!!
    assertThat(observation.hasUsableMedia()).isTrue()
  }

  @Test
  fun `images only returns still-image media`() {
    val observation = anObservation(media = listOf(aStillImage())).getOrNull()!!
    assertThat(observation.images().size).isEqualTo(1)
  }

  @Test
  fun `isVerified reflects the identification verification status`() {
    val verified = either {
      CachedObservation.of(
        id = 1L,
        taxonId = 1L,
        gbifRef = GbifReference.of(gbifId = 42L),
        eventDate = LocalDate.of(2024, 5, 1),
        location = Location(),
        identification = Identification(verificationStatus = VerificationStatus.VERIFIED),
        media = listOf(aStillImage()),
      )
    }.getOrNull()!!

    assertThat(verified.isVerified()).isTrue()
  }
}
