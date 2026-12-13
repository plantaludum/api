package org.plantaludum.base.observation.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class ObservationTest {

  private fun aStillImage(
    taxonId: String = "1",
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

  private fun aCreditedImage(
    url: String = "https://example.org/photo.jpg",
    licenseType: LicenseType = LicenseType.CC_BY_NC,
    rightsHolder: String? = null,
    creator: String? = null,
  ) = either {
    MediaItem.of(
      id = 1L,
      taxonId = "1",
      type = MediaType.STILL_IMAGE,
      url = url,
      license = License(type = licenseType, rightsHolder = rightsHolder),
      creator = creator,
    )
  }.getOrNull()!!

  private fun anObservation(id: Long = 1L, taxonId: String = "1", media: List<MediaItem> = listOf(aStillImage(taxonId))) = either {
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
        taxonId = "1",
        gbifRef = GbifReference.of(gbifId = 42L),
        eventDate = LocalDate.of(2024, 5, 1),
        location = Location(),
        identification = Identification(verificationStatus = VerificationStatus.VERIFIED),
        media = listOf(aStillImage()),
      )
    }.getOrNull()!!

    assertThat(verified.isVerified()).isTrue()
  }

  @Test
  fun `attribution text credits the holder and the licence`() {
    val image = aCreditedImage(licenseType = LicenseType.CC_BY_NC, creator = "Alexpttnt")

    assertThat(image.attributionText()).isEqualTo("Alexpttnt — CC_BY_NC")
  }

  @Test
  fun `attribution text omits an unknown licence`() {
    val image = aCreditedImage(licenseType = LicenseType.UNKNOWN, creator = "Ed Dolphin")

    assertThat(image.attributionText()).isEqualTo("Ed Dolphin")
  }

  @Test
  fun `attribution text prefers the rights holder over the creator`() {
    val image = aCreditedImage(rightsHolder = "Natural History Museum", creator = "A. Photographer")

    assertThat(image.attributionText()).isEqualTo("Natural History Museum — CC_BY_NC")
  }

  private fun withDetail(
    id: Long = 1L,
    eventTime: LocalTime? = null,
    locality: String? = null,
    institutionCode: String? = null,
    sourceUrl: String? = null,
  ): Observation = either {
    CachedObservation.of(
      id = id,
      taxonId = "1",
      gbifRef = GbifReference.of(gbifId = 42L, institutionCode = institutionCode, sourceUrl = sourceUrl),
      eventDate = LocalDate.of(2024, 5, 1),
      location = Location(countryCode = "FR", locality = locality),
      identification = Identification(),
      media = listOf(aStillImage()),
      eventTime = eventTime,
    )
  }.getOrNull()!!

  @Test
  fun `withOccurrenceDetail copies the fresh detail and keeps the identity`() {
    val stored = withDetail(id = 7L)
    val fresh = withDetail(id = 0L, eventTime = LocalTime.of(10, 59, 13), locality = "Madrid", institutionCode = "iNaturalist", sourceUrl = "https://example.org/o/1")

    val merged = stored.withOccurrenceDetail(fresh)

    assertThat(merged.id.value).isEqualTo(7L)
    assertThat(merged.eventTime).isEqualTo(LocalTime.of(10, 59, 13))
    assertThat(merged.location.locality).isEqualTo("Madrid")
    assertThat(merged.location.countryCode).isEqualTo("FR")
    assertThat(merged.gbifRef.institutionCode).isEqualTo("iNaturalist")
    assertThat(merged.gbifRef.sourceUrl).isEqualTo("https://example.org/o/1")
    assertThat(stored.occurrenceDetailDiffersFrom(fresh)).isTrue()
  }

  @Test
  fun `withOccurrenceDetail never erases a known value with an absent one`() {
    val stored = withDetail(eventTime = LocalTime.NOON, locality = "Madrid", institutionCode = "iNaturalist", sourceUrl = "https://example.org/o/1")
    val fresh = withDetail()

    val merged = stored.withOccurrenceDetail(fresh)

    assertThat(merged.eventTime).isEqualTo(LocalTime.NOON)
    assertThat(merged.location.locality).isEqualTo("Madrid")
    assertThat(merged.gbifRef.institutionCode).isEqualTo("iNaturalist")
    assertThat(merged.gbifRef.sourceUrl).isEqualTo("https://example.org/o/1")
    assertThat(stored.occurrenceDetailDiffersFrom(fresh)).isFalse()
  }
}
