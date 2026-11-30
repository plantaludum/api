package org.plantaludum.base.taxon.application.workflows

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.VernacularName

class GetTaxonUseCaseTest {

  private fun aTaxon(id: Long, usageKey: Long, vernacularNames: List<VernacularName> = emptyList()) = either {
    RegisteredTaxon.of(
      id = id,
      scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
      lineage = Lineage.of(emptyList()),
      gbifReference = GbifReference.of(usageKey),
      vernacularNames = vernacularNames,
    )
  }.getOrNull()!!

  private fun frenchName(name: String, preferred: Boolean = false) =
    either { VernacularName.of(name, preferred = preferred) }.getOrNull()!!

  @Test
  fun `returns the taxon when found`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(aTaxon(id = 1L, usageKey = 3170048L))
      val useCase = GetTaxonUseCase(findTaxonPort, FakeVernacularNameTopUp())

      val result = useCase.execute(GetTaxonWithIdQuery(taxonId = 1L))

      result.fold(
        { throw AssertionError("expected a taxon, got error $it") },
        { assertThat(it.taxonDto.id).isEqualTo(1L) },
      )
    }
  }

  @Test
  fun `executeBatch returns found taxa keyed by id and omits unknown ids`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(aTaxon(id = 1L, usageKey = 3170048L))
      findTaxonPort.seed(aTaxon(id = 2L, usageKey = 3170049L))
      val useCase = GetTaxonUseCase(findTaxonPort, FakeVernacularNameTopUp())

      // id 99 is unknown -> absent from the result; duplicate ids collapse to one lookup.
      val result = useCase.executeBatch(GetTaxaWithIdsQuery(taxonIds = listOf(1L, 2L, 99L, 1L)))

      result.fold(
        { throw AssertionError("expected taxa, got error $it") },
        { assertThat(it.taxa.keys.toList()).containsExactlyInAnyOrder(1L, 2L) },
      )
    }
  }

  @Test
  fun `returns TaxonNotFoundError when missing`() {
    runBlocking {
      val useCase = GetTaxonUseCase(FakeFindTaxonPort(), FakeVernacularNameTopUp())

      val result = useCase.execute(GetTaxonWithIdQuery(taxonId = 99L))

      result.fold(
        { assertThat(it).isInstanceOf(TaxonNotFoundError::class) },
        { throw AssertionError("expected TaxonNotFoundError, got success") },
      )
    }
  }

  @Test
  fun `batch requests a vernacular top-up only for taxa without a French name`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(aTaxon(id = 1L, usageKey = 3170048L))
      findTaxonPort.seed(aTaxon(id = 2L, usageKey = 3170049L, vernacularNames = listOf(frenchName("Pavot"))))
      val topUp = FakeVernacularNameTopUp()

      GetTaxonUseCase(findTaxonPort, topUp).executeBatch(GetTaxaWithIdsQuery(taxonIds = listOf(1L, 2L)))

      assertThat(topUp.requests).isEqualTo(listOf(listOf(1L)))
    }
  }

  @Test
  fun `exposes the preferred French vernacular name`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(
        aTaxon(
          id = 1L,
          usageKey = 3170048L,
          vernacularNames = listOf(frenchName("Coquelicot"), frenchName("Pavot", preferred = true)),
        ),
      )

      val result = GetTaxonUseCase(findTaxonPort, FakeVernacularNameTopUp()).execute(GetTaxonWithIdQuery(taxonId = 1L))

      result.fold(
        { throw AssertionError("expected a taxon, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isEqualTo("Pavot") },
      )
    }
  }

  @Test
  fun `exposes a null vernacular name when no French name is known`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort()
      findTaxonPort.seed(aTaxon(id = 1L, usageKey = 3170048L))

      val result = GetTaxonUseCase(findTaxonPort, FakeVernacularNameTopUp()).execute(GetTaxonWithIdQuery(taxonId = 1L))

      result.fold(
        { throw AssertionError("expected a taxon, got error $it") },
        { assertThat(it.taxonDto.vernacularName).isEqualTo(null) },
      )
    }
  }
}
