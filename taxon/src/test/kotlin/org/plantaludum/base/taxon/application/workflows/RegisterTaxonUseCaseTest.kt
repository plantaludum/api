package org.plantaludum.base.taxon.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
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

  private fun dtoFixture(usageKey: Long = 3170048L) = TaxonDtoIn(
    scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
    lineage = listOf(TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM")),
    gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
  )

  @Test
  fun `registers a new taxon and returns its assigned id`() {
    runBlocking {
      val useCase = RegisterTaxonUseCase(FakeFindTaxonPort(), FakeTaxonEventPort())

      val result = useCase.execute(RegisterTaxonCommand(dtoFixture()))

      result.fold(
        { throw AssertionError("expected success, got error $it") },
        { assertThat(it.taxonId).isEqualTo(1L) },
      )
    }
  }

  @Test
  fun `rejects a duplicate gbif usage key`() {
    runBlocking {
      val existing = either {
        RegisteredTaxon.of(
          id = 1L,
          scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
          lineage = Lineage.of(emptyList()),
          gbifReference = GbifReference.of(3170048L),
        )
      }.getOrNull()!!
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(existing)
      val useCase = RegisterTaxonUseCase(findTaxonPort, FakeTaxonEventPort())

      val result = useCase.execute(RegisterTaxonCommand(dtoFixture(usageKey = 3170048L)))

      result.fold(
        { assertThat(it).isInstanceOf(TaxonAlreadyExistError::class) },
        { throw AssertionError("expected TaxonAlreadyExistError, got success") },
      )
    }
  }

  @Test
  fun `rejects an invalid dto`() {
    runBlocking {
      val useCase = RegisterTaxonUseCase(FakeFindTaxonPort(), FakeTaxonEventPort())
      val invalidDto = dtoFixture(usageKey = -1L)

      val result = useCase.execute(RegisterTaxonCommand(invalidDto))

      result.fold(
        { assertThat(it).isInstanceOf(ApplicationError.Validation::class) },
        { throw AssertionError("expected a validation error, got success") },
      )
    }
  }
}
