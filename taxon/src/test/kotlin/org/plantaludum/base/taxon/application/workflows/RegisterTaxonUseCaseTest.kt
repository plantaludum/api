package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.plantaludum.common.workflow.ServerError
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoIn
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRefDtoIn
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.common.application.error.ApplicationError

class RegisterTaxonUseCaseTest {

  private fun dtoFixture(usageKey: Long = 3170048L, vernacularName: String? = null) = TaxonDtoIn(
    scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
    lineage = listOf(TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM")),
    gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
    vernacularName = vernacularName,
  )

  private fun useCase(
    findTaxonPort: FakeFindTaxonPort = FakeFindTaxonPort(),
    observationIngestionPort: FakeObservationIngestionPort = FakeObservationIngestionPort(),
    gbifVernacularNamePort: FakeGbifVernacularNamePort = FakeGbifVernacularNamePort(),
  ) = RegisterTaxonUseCase(findTaxonPort, FakeTaxonEventPort(), observationIngestionPort, gbifVernacularNamePort)

  @Test
  fun `registers a new taxon whose id is its gbif usage key`() {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonId).isEqualTo(3170048L) },
      )
    }
  }

  @Test
  fun `rejects a duplicate gbif usage key`() {
    runBlocking {
      // id == gbif usage key, per the invariant RegisterTaxonUseCase now relies on.
      val existing = either {
        RegisteredTaxon.of(
          id = 3170048L,
          scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
          lineage = Lineage.of(emptyList()),
          gbifReference = GbifReference.of(3170048L),
        )
      }.getOrNull()!!
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(existing)

      val result = useCase(findTaxonPort = findTaxonPort).execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { assertThat(it).isInstanceOf(TaxonAlreadyExistError::class) },
        { throw AssertionError("expected TaxonAlreadyExistError, got success") },
      )
    }
  }

  @Test
  fun `triggers an observation pre-warm with the registered taxon id`() {
    runBlocking {
      val observationIngestionPort = FakeObservationIngestionPort()

      val result = useCase(observationIngestionPort = observationIngestionPort)
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(observationIngestionPort.lastCall).isEqualTo(it.taxonId) },
      )
    }
  }

  @Test
  fun `still registers the taxon when the observation pre-warm fails`() {
    runBlocking {
      val prewarmFails = useCase(
        observationIngestionPort = FakeObservationIngestionPort(result = Either.Left(ServerError("gbif unavailable"))),
      )

      val result = prewarmFails.execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonId).isEqualTo(3170048L) },
      )
    }
  }

  @Test
  fun `rejects an invalid dto`() {
    runBlocking {
      val result = useCase().execute(RegisterTaxonCommand(dtoFixture(usageKey = -1L)))

      result.fold(
        { assertThat(it).isInstanceOf(ApplicationError.Validation::class) },
        { throw AssertionError("expected a validation error, got success") },
      )
    }
  }

  @Test
  fun `rejects a blank supplied vernacular name`() {
    runBlocking {
      val gbif = FakeGbifVernacularNamePort(result = Either.Right("Coquelicot"))

      val result = useCase(gbifVernacularNamePort = gbif)
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L, vernacularName = "   ")))

      result.fold(
        { assertThat(it).isInstanceOf(ApplicationError.Validation::class) },
        { throw AssertionError("expected a validation error, got success") },
      )
      assertThat(gbif.calls).isEmpty()
    }
  }

  @Test
  fun `keeps a supplied vernacular name and never calls GBIF`() {
    runBlocking {
      val gbif = FakeGbifVernacularNamePort(result = Either.Right("should not be used"))

      val result = useCase(gbifVernacularNamePort = gbif)
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L, vernacularName = "Coquelicot")))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isEqualTo("Coquelicot") },
      )
      assertThat(gbif.calls).isEmpty()
    }
  }

  @Test
  fun `enriches a missing vernacular name from GBIF`() {
    runBlocking {
      val gbif = FakeGbifVernacularNamePort(result = Either.Right("Coquelicot"))

      val result = useCase(gbifVernacularNamePort = gbif)
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isEqualTo("Coquelicot") },
      )
      assertThat(gbif.calls).isEqualTo(listOf(3170048L))
    }
  }

  @Test
  fun `registers without a name when GBIF fails`() {
    runBlocking {
      val gbif = FakeGbifVernacularNamePort(result = Either.Left(ServerError("gbif timeout")))

      val result = useCase(gbifVernacularNamePort = gbif)
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isNull() },
      )
    }
  }

  @Test
  fun `registers without a name when GBIF knows no French name`() {
    runBlocking {
      val result = useCase(gbifVernacularNamePort = FakeGbifVernacularNamePort(result = Either.Right(null)))
        .execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isNull() },
      )
    }
  }
}
