package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.Identification
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.common.workflow.ServerError
import java.time.LocalDate

class GetImagesForTaxonUseCaseTest {

  private fun anObservation(gbifId: Long, taxonId: String = "1") = either {
    CachedObservation.of(
      id = 0L,
      taxonId = taxonId,
      gbifRef = GbifReference.of(gbifId),
      eventDate = LocalDate.of(2024, 5, 1),
      location = Location(),
      identification = Identification(),
      media = listOf(
        MediaItem.of(
          id = 0L,
          taxonId = taxonId,
          type = MediaType.STILL_IMAGE,
          url = "https://example.org/$gbifId.jpg",
          license = License(type = LicenseType.CC_BY),
        )
      ),
    )
  }.getOrNull()!!

  @Test
  fun `serves cached images without calling GBIF when the cache already has enough`() {
    runBlocking {
      val store = FakeObservationStore()
      store.seed(anObservation(gbifId = 1L))
      val gbif = FakeGbifOccurrenceClientPort()
      val ingestUseCase = IngestObservationsForTaxonUseCase(gbif, store, store)
      val useCase = GetImagesForTaxonUseCase(store, ingestUseCase)

      val result = useCase.execute(GetImagesForTaxonQuery(taxonId = "1", limit = 1))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.images).hasSize(1) },
      )
      assertThat(gbif.lastCall).isNull()
    }
  }

  @Test
  fun `tops up from GBIF when the cache is insufficient`() {
    runBlocking {
      val store = FakeObservationStore()
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Right(listOf(anObservation(gbifId = 1L))))
      val ingestUseCase = IngestObservationsForTaxonUseCase(gbif, store, store)
      val useCase = GetImagesForTaxonUseCase(store, ingestUseCase)

      val result = useCase.execute(GetImagesForTaxonQuery(taxonId = "1", limit = 1))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.images).hasSize(1) },
      )
      assertThat(gbif.lastCall).isEqualTo("1")
    }
  }

  @Test
  fun `falls back to whatever is cached when the GBIF top-up fails`() {
    runBlocking {
      val store = FakeObservationStore()
      store.seed(anObservation(gbifId = 1L))
      val gbif = FakeGbifOccurrenceClientPort(result = Either.Left(ServerError("gbif unavailable")))
      val ingestUseCase = IngestObservationsForTaxonUseCase(gbif, store, store)
      val useCase = GetImagesForTaxonUseCase(store, ingestUseCase)

      val result = useCase.execute(GetImagesForTaxonQuery(taxonId = "1", limit = 5))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.images).hasSize(1) },
      )
    }
  }
}
