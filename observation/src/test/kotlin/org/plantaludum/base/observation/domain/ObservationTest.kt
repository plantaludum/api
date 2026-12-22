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
  ) = either {
    MediaItem.of(
      id = 1L,
      taxonId = "1",
      type = MediaType.STILL_IMAGE,
      url = url,
      license = License(type = licenseType, rightsHolder = rightsHolder),
    )
  }.getOrNull()!!

  private fun anObservation(id: Long = 1L, taxonId: String = "1", media: List<MediaItem> = listOf(aStillImage(taxonId))) = either {
    CachedObservation.of(
      id = id,
      taxonId = taxonId,
      gbifRef = GbifReference.of(gbifId = 42L),
      eventDate = LocalDate.of(2024, 5, 1),
      location = Location(),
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
  fun `hasUsableMedia is false when the only image licence is unknown`() {
    val observation = anObservation(media = listOf(aStillImage(licenseType = LicenseType.UNKNOWN))).getOrNull()!!
    assertThat(observation.hasUsableMedia()).isEqualTo(false)
  }

  @Test
  fun `withoutUnknownLicences keeps the photos of a known licence only`() {
    val observation = anObservation(
      media = listOf(aStillImage(licenseType = LicenseType.UNKNOWN), aStillImage(licenseType = LicenseType.CC_BY)),
    ).getOrNull()!!

    assertThat(observation.withoutUnknownLicences().media.map { it.license.type }).isEqualTo(listOf(LicenseType.CC_BY))
  }

  @Test
  fun `images only returns still-image media`() {
    val observation = anObservation(media = listOf(aStillImage())).getOrNull()!!
    assertThat(observation.images().size).isEqualTo(1)
  }

  @Test
  fun `an observation belongs to its exact taxon and to its species`() {
    val variety = either {
      CachedObservation.of(
        id = 1L,
        taxonId = "VAR1",
        speciesTaxonId = "SP1",
        gbifRef = GbifReference.of(gbifId = 42L),
        eventDate = LocalDate.of(2024, 5, 1),
        location = Location(),
        media = listOf(aStillImage("VAR1")),
      )
    }.getOrNull()!!

    assertThat(variety.belongsTo("VAR1")).isTrue()
    assertThat(variety.belongsTo("SP1")).isTrue()
    assertThat(variety.belongsTo("OTHER")).isEqualTo(false)
  }

  @Test
  fun `attribution text credits the holder and the licence`() {
    val image = aCreditedImage(licenseType = LicenseType.CC_BY_NC, rightsHolder = "Alexpttnt")

    assertThat(image.attributionText()).isEqualTo("Alexpttnt — CC_BY_NC")
  }

  @Test
  fun `attribution text omits an unknown licence`() {
    val image = aCreditedImage(licenseType = LicenseType.UNKNOWN, rightsHolder = "Ed Dolphin")

    assertThat(image.attributionText()).isEqualTo("Ed Dolphin")
  }

  @Test
  fun `attribution text names an unknown holder`() {
    assertThat(aCreditedImage().attributionText()).isEqualTo("Unknown — CC_BY_NC")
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
