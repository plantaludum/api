package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.common.workflow.ServerError
import java.time.LocalDate

class IngestObservationsForTaxonUseCaseTest {

  private fun anObservation(
    gbifId: Long,
    taxonId: String = "1",
    licenseType: LicenseType = LicenseType.CC_BY,
  ) = either {
    CachedObservation.of(
      id = 0L,
      taxonId = taxonId,
      gbifRef = GbifReference.of(gbifId),
      eventDate = LocalDate.of(2024, 5, 1),
      location = Location(),
      media = listOf(
        MediaItem.of(
          id = 0L,
          taxonId = taxonId,
          type = MediaType.STILL_IMAGE,
          url = "https://example.org/$gbifId.jpg",
          license = License(type = licenseType),
        )
      ),
    )
  }.getOrNull()!!

  @Test
  fun `ingests newly fetched observations and returns the count`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L), anObservation(gbifId = 2L))))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort())

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 10))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.ingestedCount).isEqualTo(2) },
      )
    }
  }

  @Test
  fun `does not re-ingest an observation already cached by gbifId`() {
    runBlocking {
      val store = FakeObservationStore()
      store.seed(anObservation(gbifId = 1L))
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L), anObservation(gbifId = 2L))))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort())

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 10))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.ingestedCount).isEqualTo(1) },
      )
    }
  }

  @Test
  fun `does not ingest observations whose media is not reusable`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(
          listOf(
            anObservation(gbifId = 1L, licenseType = LicenseType.CC_BY),
            anObservation(gbifId = 2L, licenseType = LicenseType.ALL_RIGHTS_RESERVED),
          ),
        ),
      )
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort())

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 10))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.ingestedCount).isEqualTo(1) },
      )
    }
  }

  @Test
  fun `pages past a batch that yielded too few usable observations`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(
        result = Either.Right(
          listOf(
            anObservation(gbifId = 1L, licenseType = LicenseType.ALL_RIGHTS_RESERVED),
            anObservation(gbifId = 2L, licenseType = LicenseType.ALL_RIGHTS_RESERVED),
          ),
        ),
        subsequentPages = listOf(listOf(anObservation(gbifId = 3L))),
      )
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort())

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 2))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.ingestedCount).isEqualTo(1) },
      )
      assertThat(gbif.calls[1].offset).isEqualTo(2)
    }
  }

  @Test
  fun `propagates a gbif failure`() {    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Left(ServerError("gbif unavailable")))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort())

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 10))

      assertThat(result.isLeft()).isTrue()
    }
  }

  @Test
  fun `attaches each new observation to the species of its taxon before saving`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L, taxonId = "VAR1"))))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort(mapOf("VAR1" to "SP1")))

      useCase.execute(IngestObservationsForTaxonCommand(taxonId = "VAR1", limit = 10))

      assertThat(store.ofTaxon("SP1").single().speciesTaxonId?.value).isEqualTo("SP1")
    }
  }

  @Test
  fun `a failing species resolution saves nothing`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L))))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort(failing = true))

      val result = useCase.execute(IngestObservationsForTaxonCommand(taxonId = "1", limit = 10))

      assertThat(result.isLeft()).isEqualTo(true)
      assertThat(store.ofTaxon("1")).isEqualTo(emptyList())
    }
  }

  @Test
  fun `an observation of a taxon unknown to the referential is attached to the requested taxon`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L, taxonId = "NOTINGESTED"))))
      val useCase = IngestObservationsForTaxonUseCase(gbif, store, store, FakeTaxonResolutionPort(mapOf("SP1" to "SP1")))

      useCase.execute(IngestObservationsForTaxonCommand(taxonId = "SP1", limit = 10))

      val saved = store.ofTaxon("SP1").single()
      assertThat(saved.taxonId.value).isEqualTo("SP1")
      assertThat(saved.speciesTaxonId?.value).isEqualTo("SP1")
    }
  }
}
