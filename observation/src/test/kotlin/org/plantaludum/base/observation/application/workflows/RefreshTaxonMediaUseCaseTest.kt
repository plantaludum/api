package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.ServerError
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RefreshTaxonMediaUseCaseTest {

  private val now = Instant.parse("2026-11-30T12:00:00Z")
  private val clock = Clock.fixed(now, ZoneOffset.UTC)
  private fun anObservation(
    gbifId: Long,
    id: Long = 0L,
    taxonId: String = "1",
    licenseType: LicenseType = LicenseType.CC_BY,
    url: String = "https://example.org/$gbifId.jpg",
    institutionCode: String? = null,
    eventTime: java.time.LocalTime? = null,
    locality: String? = null,
    hasDeclaredLicense: Boolean = true,
  ): Observation = either {
    CachedObservation.of(
      id = id,
      taxonId = taxonId,
      gbifRef = GbifReference.of(gbifId, institutionCode = institutionCode),
      eventTime = eventTime,
      eventDate = java.time.LocalDate.of(2024, 5, 1),
      location = Location(locality = locality),
      media = listOf(
        MediaItem.of(
          id = 0L,
          taxonId = taxonId,
          type = MediaType.STILL_IMAGE,
          url = url,
          license = License(type = licenseType),
          hasDeclaredLicense = hasDeclaredLicense,
        )
      ),
    )
  }.getOrNull()!!

  private fun useCase(
    gbif: FakeGbifOccurrenceClientPort,
    store: FakeObservationStore,
    state: FakeMediaRefreshStatePort,
    resolution: FakeTaxonResolutionPort = FakeTaxonResolutionPort(),
  ) = RefreshTaxonMediaUseCase(
    gbifOccurrenceClientPort = gbif,
    findObservationPort = store,
    observationEventPort = store,
    mediaRefreshStatePort = state,
    taxonResolutionPort = resolution,
    guardTtl = Duration.ofDays(30),
    failedRetryTtl = Duration.ofHours(1),
    maxCachedObservations = 10,
    clock = clock,
  )

  @Test
  fun `adds observations for a taxon with an empty cache`() {
    runBlocking {
      val store = FakeObservationStore()
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(listOf(anObservation(1L), anObservation(2L))),
      )

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(event.observationsAdded).isEqualTo(2)
      assertThat(store.ofTaxon("1")).hasSize(2)
      assertThat(state.recorded.single().outcome).isEqualTo(RefreshOutcome.REFRESHED)
    }
  }

  @Test
  fun `caps new observations at the per-taxon cache ceiling`() {
    runBlocking {
      val store = FakeObservationStore()
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right((1L..20L).map { anObservation(it) }))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.observationsAdded).isEqualTo(10)
      assertThat(store.ofTaxon("1")).hasSize(10)
    }
  }

  @Test
  fun `does not add observations when the cache is already full`() {
    runBlocking {
      val store = FakeObservationStore().apply { (1L..10L).forEach { seed(anObservation(it, id = it)) } }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right((1L..15L).map { anObservation(it) }),
      )

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.observationsAdded).isEqualTo(0)
      assertThat(store.ofTaxon("1")).hasSize(10)
    }
  }

  @Test
  fun `does not rewrite cached observations when nothing changed`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L)) }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L))))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.UP_TO_DATE)
      assertThat(event.mediaLicensesUpdated).isEqualTo(0)
      assertThat(store.refreshAllCalls).isEqualTo(0)
    }
  }

  @Test
  fun `repairs an unknown licence on a cached observation and keeps its id`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L, licenseType = LicenseType.UNKNOWN)) }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L, licenseType = LicenseType.CC_BY_NC))))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(event.mediaLicensesUpdated).isEqualTo(1)
      val refreshed = store.ofTaxon("1").single()
      assertThat(refreshed.id.value).isEqualTo(10L)
      assertThat(refreshed.media.single().license.type).isEqualTo(LicenseType.CC_BY_NC)
    }
  }

  @Test
  fun `refresh hides a contradictory ND URL and preserves another photo absent from the source response`() = runBlocking {
    val old = anObservation(1L, id = 10L)
    val other = anObservation(1L, url = "https://example.org/other.jpg").media.single()
    val restricted = anObservation(1L, licenseType = LicenseType.NO_DERIVATIVES)
    val store = FakeObservationStore().apply { seed(old.withMedia(old.media + other)) }
    val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(restricted.withMedia(old.media + restricted.media))))

    useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1"))

    assertThat(store.ofTaxon("1").single().reusableImages().map { it.url.value })
      .isEqualTo(listOf(other.url.value))

    val newPhoto = anObservation(1L, url = "https://example.org/new.jpg").media.single()
    val withoutLicense = anObservation(1L, hasDeclaredLicense = false)
    val later = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(withoutLicense.withMedia(withoutLicense.media + newPhoto))))
    useCase(later, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1"))

    assertThat(store.ofTaxon("1").single().reusableImages().map { it.url.value }.toSet())
      .isEqualTo(setOf(other.url.value, newPhoto.url.value))
  }

  @Test
  fun `refresh does not clear a source confirmed ND restriction using the occurrence fallback`() = runBlocking {
    val old = anObservation(1L, id = 10L, licenseType = LicenseType.NO_DERIVATIVES)
    val store = FakeObservationStore().apply { seed(old) }
    val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L, hasDeclaredLicense = false))))

    useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1"))

    assertThat(store.ofTaxon("1").single().reusableImages()).isEqualTo(emptyList())
  }

  @Test
  fun `refresh remembers a newly restricted URL even when no photo is displayable`() = runBlocking {
    val old = anObservation(1L, id = 10L, licenseType = LicenseType.NO_DERIVATIVES)
    val url = "https://example.org/new.jpg"
    val store = FakeObservationStore().apply { seed(old) }
    val fresh = anObservation(1L, url = url, licenseType = LicenseType.NO_DERIVATIVES)
    val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(fresh)))
    useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1"))
    assertThat(store.ofTaxon("1").single().media.associate { it.url.value to it.license.type }[url])
      .isEqualTo(LicenseType.NO_DERIVATIVES)
  }

  @Test
  fun `never degrades a known licence to unknown`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L, licenseType = LicenseType.CC_BY)) }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L, licenseType = LicenseType.UNKNOWN))))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.mediaLicensesUpdated).isEqualTo(0)
      assertThat(store.ofTaxon("1").single().media.single().license.type)
        .isEqualTo(LicenseType.CC_BY)
    }
  }

  @Test
  fun `does not add an observation whose only photo has an unknown licence`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L, licenseType = LicenseType.UNKNOWN))))

      val event = useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.observationsAdded).isEqualTo(0)
      assertThat(store.ofTaxon("1")).isEqualTo(emptyList())
    }
  }

  @Test
  fun `a new photo of unknown licence is not added to a cached observation`() {
    runBlocking {
      val old = anObservation(1L, id = 10L, licenseType = LicenseType.CC_BY)
      val store = FakeObservationStore().apply { seed(old) }
      val unknown = anObservation(1L, url = "https://example.org/unknown.jpg", licenseType = LicenseType.UNKNOWN).media.single()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(old.withMedia(old.media + unknown))))

      useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1", force = true))

      assertThat(store.ofTaxon("1").single().media.map { it.url.value }).isEqualTo(listOf(old.media.single().url.value))
    }
  }

  @Test
  fun `records nothing at source when GBIF has no usable media`() {
    runBlocking {
      val store = FakeObservationStore()
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(emptyList()))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
      assertThat(state.recorded.single().outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
    }
  }

  @Test
  fun `skips a taxon whose guard has not elapsed without calling GBIF`() {
    runBlocking {
      val store = FakeObservationStore()
      val state = FakeMediaRefreshStatePort().apply {
        set("1", RefreshAttempt(at = now.minus(Duration.ofDays(2)), outcome = RefreshOutcome.NOTHING_AT_SOURCE))
      }
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L))))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.SKIPPED_RECENT_ATTEMPT)
      assertThat(gbif.calls).hasSize(0)
    }
  }

  @Test
  fun `force bypasses the guard`() {
    runBlocking {
      val store = FakeObservationStore()
      val state = FakeMediaRefreshStatePort().apply {
        set("1", RefreshAttempt(at = now.minus(Duration.ofDays(2)), outcome = RefreshOutcome.NOTHING_AT_SOURCE))
      }
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L))))

      val event = useCase(gbif, store, state)
        .execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(gbif.calls.isNotEmpty()).isEqualTo(true)
    }
  }

  @Test
  fun `retries a recent failure much sooner than an empty answer`() {
    runBlocking {
      val store = FakeObservationStore()
      val failed = FakeMediaRefreshStatePort().apply {
        set("1", RefreshAttempt(at = now.minus(Duration.ofHours(2)), outcome = RefreshOutcome.FAILED))
      }
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(emptyList()))

      val retried = useCase(gbif, store, failed).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!
      assertThat(retried.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
      assertThat(gbif.calls.isNotEmpty()).isEqualTo(true)

      val emptyAnswered = FakeMediaRefreshStatePort().apply {
        set("2", RefreshAttempt(at = now.minus(Duration.ofDays(2)), outcome = RefreshOutcome.NOTHING_AT_SOURCE))
      }
      val skipped = useCase(gbif, store, emptyAnswered).execute(RefreshTaxonMediaCommand(taxonId = "2")).getOrNull()!!
      assertThat(skipped.outcome).isEqualTo(RefreshOutcome.SKIPPED_RECENT_ATTEMPT)
    }
  }

  @Test
  fun `reports a GBIF failure as an outcome instead of throwing`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L)) }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Left(ServerError("gbif unavailable")))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.FAILED)
      assertThat(state.recorded.single().outcome).isEqualTo(RefreshOutcome.FAILED)
    }
  }

  @Test
  fun `a second forced run with identical data rewrites nothing`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L, licenseType = LicenseType.UNKNOWN)) }
      val state = FakeMediaRefreshStatePort()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L, licenseType = LicenseType.CC_BY_NC))))

      useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1")).getOrNull()!!
      val second = useCase(gbif, store, state)
        .execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(second.outcome).isEqualTo(RefreshOutcome.UP_TO_DATE)
      assertThat(second.mediaLicensesUpdated).isEqualTo(0)
      assertThat(store.refreshAllCalls).isEqualTo(1)
    }
  }

  @Test
  fun `keeps a cached observation whose refreshed media would have no displayable image`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 201L, licenseType = LicenseType.CC_BY)) }
      val state = FakeMediaRefreshStatePort()
      val degraded = anObservation(1L, licenseType = LicenseType.ALL_RIGHTS_RESERVED)
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(degraded)))

      val event = useCase(gbif, store, state).execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.UP_TO_DATE)
      assertThat(event.mediaNotRefreshed).isEqualTo(1)
      assertThat(store.refreshAllCalls).isEqualTo(0)
      assertThat(store.ofTaxon("1").single().media.single().license.type).isEqualTo(LicenseType.CC_BY)
    }
  }

  @Test
  fun `the read path asks GBIF for its own target and page count`() {
    runBlocking {
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(listOf(anObservation(1L))),
        subsequentPages = listOf(listOf(anObservation(2L)), listOf(anObservation(3L))),
      )
      useCase(gbif, FakeObservationStore(), FakeMediaRefreshStatePort())
        .execute(RefreshTaxonMediaCommand(taxonId = "1", fetchTarget = 20, fetchPages = 2))

      assertThat(gbif.calls.map { it.limit }.distinct()).isEqualTo(listOf(20))
      assertThat(gbif.calls).hasSize(2)
    }
  }

  @Test
  fun `the CLI defaults still read up to three pages of 300`() {
    runBlocking {
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(listOf(anObservation(1L))),
        subsequentPages = listOf(listOf(anObservation(2L)), listOf(anObservation(3L)), listOf(anObservation(4L))),
      )
      useCase(gbif, FakeObservationStore(), FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1"))

      assertThat(gbif.calls.map { it.limit }.distinct()).isEqualTo(listOf(300))
      assertThat(gbif.calls).hasSize(3)
    }
  }

  @Test
  fun `completes the occurrence detail of a cached observation, keeps its id and counts it`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L)) }
      val fresh = anObservation(1L, institutionCode = "iNaturalist", eventTime = java.time.LocalTime.of(10, 59, 13), locality = "Madrid")
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(fresh)))

      val event = useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.outcome).isEqualTo(RefreshOutcome.REFRESHED)
      assertThat(event.occurrencesDetailUpdated).isEqualTo(1)
      val stored = store.ofTaxon("1").single()
      assertThat(stored.id.value).isEqualTo(10L)
      assertThat(stored.gbifRef.institutionCode).isEqualTo("iNaturalist")
      assertThat(stored.eventTime).isEqualTo(java.time.LocalTime.of(10, 59, 13))
      assertThat(stored.location.locality).isEqualTo("Madrid")
    }
  }

  @Test
  fun `a detail that GBIF stops publishing is not erased, and a second run rewrites nothing`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L, institutionCode = "iNaturalist", locality = "Madrid")) }
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(1L))))
      val useCase = useCase(gbif, store, FakeMediaRefreshStatePort())

      val event = useCase.execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.occurrencesDetailUpdated).isEqualTo(0)
      assertThat(store.refreshAllCalls).isEqualTo(0)
      assertThat(store.ofTaxon("1").single().gbifRef.institutionCode).isEqualTo("iNaturalist")
    }
  }

  @Test
  fun `a detail refresh of an observation that lost its displayable image is skipped`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 201L, licenseType = LicenseType.ALL_RIGHTS_RESERVED)) }
      val fresh = anObservation(1L, licenseType = LicenseType.ALL_RIGHTS_RESERVED, institutionCode = "iNaturalist")
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(fresh)))

      val event = useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.occurrencesDetailUpdated).isEqualTo(0)
      assertThat(event.mediaNotRefreshed).isEqualTo(1)
      assertThat(store.refreshAllCalls).isEqualTo(0)
    }
  }

  @Test
  fun `new and refreshed observations are attached to their species`() {
    runBlocking {
      val store = FakeObservationStore().apply { seed(anObservation(1L, id = 10L, taxonId = "VAR1", licenseType = LicenseType.UNKNOWN)) }
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(listOf(anObservation(1L, taxonId = "VAR1", licenseType = LicenseType.CC_BY_NC), anObservation(2L, taxonId = "VAR1"))),
      )

      useCase(gbif, store, FakeMediaRefreshStatePort(), FakeTaxonResolutionPort(mapOf("VAR1" to "SP1")))
        .execute(RefreshTaxonMediaCommand(taxonId = "VAR1", force = true))

      assertThat(store.ofTaxon("SP1").map { it.gbifRef.gbifId to it.speciesTaxonId?.value }.toSet())
        .isEqualTo(setOf(1L to "SP1", 2L to "SP1"))
    }
  }

  @Test
  fun `the cache ceiling counts the observations of the taxon without loading them`() {
    runBlocking {
      val store = FakeObservationStore().apply { (1L..10L).forEach { seed(anObservation(it, id = it)) } }
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(99L))))

      val event = useCase(gbif, store, FakeMediaRefreshStatePort()).execute(RefreshTaxonMediaCommand(taxonId = "1", force = true)).getOrNull()!!

      assertThat(event.observationsAdded).isEqualTo(0)
      assertThat(event.mediaNotRefreshed).isEqualTo(10)
    }
  }
}
