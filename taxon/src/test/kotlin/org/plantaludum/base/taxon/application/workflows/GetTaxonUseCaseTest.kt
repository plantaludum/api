package org.plantaludum.base.taxon.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.common.types.LanguagePreference

class GetTaxonUseCaseTest {

  @Test
  fun `returns the taxon when found`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort().apply { seed(aTaxon("4QHKG")) }

      val result = GetTaxonUseCase(findTaxonPort).execute(GetTaxonWithIdQuery(taxonId = "4QHKG"))

      result.fold(
        { throw AssertionError("expected a taxon, got error $it") },
        {
          assertThat(it.taxonDto.id).isEqualTo("4QHKG")
          assertThat(it.taxonDto.classification.family).isEqualTo("Papaveraceae")
        },
      )
    }
  }

  @Test
  fun `executeBatch returns found taxa keyed by id and omits unknown or malformed ids`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort().apply {
        seed(aTaxon("4QHKG"))
        seed(aTaxon("3W7ZK"))
      }

      val result = GetTaxonUseCase(findTaxonPort)
        .executeBatch(GetTaxaWithIdsQuery(taxonIds = listOf("4QHKG", "3W7ZK", "ZZZZZ", "4QHKG", "not an id")))

      result.fold(
        { throw AssertionError("expected taxa, got error $it") },
        { assertThat(it.taxa.keys.toList()).containsExactlyInAnyOrder("4QHKG", "3W7ZK") },
      )
    }
  }

  @Test
  fun `returns TaxonNotFoundError when missing or malformed`() {
    runBlocking {
      listOf("ZZZZZ", "not an id").forEach { id ->
        val result = GetTaxonUseCase(FakeFindTaxonPort()).execute(GetTaxonWithIdQuery(taxonId = id))

        result.fold(
          { assertThat(it).isInstanceOf(TaxonNotFoundError::class) },
          { throw AssertionError("expected TaxonNotFoundError, got success") },
        )
      }
    }
  }

  @Test
  fun `exposes the preferred French vernacular name`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort().apply {
        seed(aTaxon("4QHKG", vernacularNames = listOf(frenchName("Coquelicot"), frenchName("Pavot", preferred = true))))
      }

      val result = GetTaxonUseCase(findTaxonPort)
        .execute(GetTaxonWithIdQuery(taxonId = "4QHKG", language = LanguagePreference.of("fra")))

      assertThat(result.getOrNull()?.taxonDto?.vernacularName).isEqualTo("Pavot")
    }
  }

  @Test
  fun `exposes a null vernacular name when no name is known`() {
    runBlocking {
      val findTaxonPort = FakeFindTaxonPort().apply { seed(aTaxon("4QHKG")) }

      val result = GetTaxonUseCase(findTaxonPort).execute(GetTaxonWithIdQuery(taxonId = "4QHKG"))

      assertThat(result.getOrNull()?.taxonDto?.vernacularName).isEqualTo(null)
    }
  }
}
