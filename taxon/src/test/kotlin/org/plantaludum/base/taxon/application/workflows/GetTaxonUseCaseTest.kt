package org.plantaludum.base.taxon.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName

class GetTaxonUseCaseTest {

  private fun aTaxon(id: Long, usageKey: Long) = either {
    RegisteredTaxon.of(
      id = id,
      scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
      lineage = Lineage.of(emptyList()),
      gbifReference = GbifReference.of(usageKey),
    )
  }.getOrNull()!!

  @Test
  fun `returns the taxon when found`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(aTaxon(id = 1L, usageKey = 3170048L))
      val useCase = GetTaxonUseCase(findTaxonPort)

      val result = useCase.execute(GetTaxonWithIdQuery(taxonId = 1L))

      result.fold(
        { throw AssertionError("expected a taxon, got error $it") },
        { assertThat(it.taxonDto.id).isEqualTo(1L) },
      )
    }
  }

  @Test
  fun `returns TaxonNotFoundError when missing`() {
    runBlocking {
      val useCase = GetTaxonUseCase(FakeFindTaxonPort())

      val result = useCase.execute(GetTaxonWithIdQuery(taxonId = 99L))

      result.fold(
        { assertThat(it).isInstanceOf(TaxonNotFoundError::class) },
        { throw AssertionError("expected TaxonNotFoundError, got success") },
      )
    }
  }
}
