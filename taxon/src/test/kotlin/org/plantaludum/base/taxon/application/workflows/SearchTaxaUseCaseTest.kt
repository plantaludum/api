package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaSearchedEvent
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

class SearchTaxaUseCaseTest {

  private class FakeTaxonMediaPort(
    private val images: Map<Long, List<MediaDtoOut>> = emptyMap(),
    private val failing: Boolean = false,
  ) : TaxonMediaPort {
    val calls = mutableListOf<Pair<List<Long>, Int>>()

    override suspend fun cachedImagesFor(taxonIds: List<Long>, perTaxon: Int): Either<WorkflowError, Map<Long, List<MediaDtoOut>>> {
      calls += taxonIds to perTaxon
      return if (failing) Either.Left(ServerError("observation down")) else Either.Right(images.filterKeys { it in taxonIds })
    }
  }

  private fun taxon(id: Long, vernacular: String? = null) = either {
    RegisteredTaxon.of(
      id = id,
      scientificName = ScientificName.of("Papaver dubium L.", "Papaver dubium", "L."),
      lineage = Lineage.of(emptyList()),
      gbifReference = GbifReference.of(id),
      vernacularNames = listOfNotNull(vernacular?.let { VernacularName.of(it, preferred = true) }),
    )
  }.getOrNull()!!

  private fun media(url: String) = MediaDtoOut(url, "StillImage", null, "Alex (CC_BY)", "CC_BY", true)

  private fun run(
    query: SearchTaxaQuery,
    find: FakeFindTaxonPort = FakeFindTaxonPort(),
    media: FakeTaxonMediaPort = FakeTaxonMediaPort(),
  ): Either<ApplicationError, TaxaSearchedEvent> = runBlocking { SearchTaxaUseCase(find, media).searchTaxa(query) }

  @Test
  fun `a blank or one-character term is a validation error and searches nothing`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }

    listOf("", "   ", " p ").forEach { term ->
      val result = run(SearchTaxaQuery(term), find)
      assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    }
    assertThat(find.searches).isEmpty()
  }

  @Test
  fun `the term is trimmed before searching`() {
    val find = FakeFindTaxonPort()

    run(SearchTaxaQuery("  pavot  "), find)

    assertThat(find.searches.single().term.value).isEqualTo("pavot")
  }

  @Test
  fun `ten excluded taxa are accepted, eleven are a validation error`() {
    val find = FakeFindTaxonPort()

    assertThat(run(SearchTaxaQuery("pavot", (1L..10L).toSet()), find).isRight()).isTrue()
    val tooMany = run(SearchTaxaQuery("pavot", (1L..11L).toSet()), find)

    assertThat(tooMany.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    assertThat(find.searches.size).isEqualTo(1)
  }

  @Test
  fun `term and exclusion errors are reported together`() {
    val error = run(SearchTaxaQuery("p", (1L..11L).toSet())).leftOrNull()!!

    assertThat(error.message.contains("at least 2")).isTrue()
    assertThat(error.message.contains("At most 10")).isTrue()
  }

  @Test
  fun `an empty page asks no images`() {
    val media = FakeTaxonMediaPort()

    val page = run(SearchTaxaQuery("pavot"), media = media).getOrNull()!!.result

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(0L)
    assertThat(media.calls).isEmpty()
  }

  @Test
  fun `each result gets its own images from one batch call, in the page order`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)); seed(taxon(3)) }
    val media = FakeTaxonMediaPort(mapOf(1L to listOf(media("a"), media("b")), 3L to listOf(media("c"))))

    val page = run(SearchTaxaQuery("papaver"), find, media).getOrNull()!!.result

    assertThat(page.items.map { it.id }).containsExactly(1L, 2L, 3L)
    assertThat(page.items[0].media.map { it.url }).containsExactly("a", "b")
    assertThat(page.items[1].media).isEmpty()
    assertThat(page.items[2].media.map { it.url }).containsExactly("c")
    assertThat(media.calls).containsExactly(listOf(1L, 2L, 3L) to 3)
  }

  @Test
  fun `a result carries both scientific names and the French name`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)) }

    val items = run(SearchTaxaQuery("papaver"), find).getOrNull()!!.result.items

    assertThat(items[0].scientificName).isEqualTo("Papaver dubium")
    assertThat(items[0].scientificNameFull).isEqualTo("Papaver dubium L.")
    assertThat(items[0].vernacularName).isEqualTo("Petit coquelicot")
    assertThat(items[1].vernacularName).isNull()
  }

  @Test
  fun `a failing image lookup serves the results without images`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }

    val page = run(SearchTaxaQuery("papaver"), find, FakeTaxonMediaPort(failing = true)).getOrNull()!!.result

    assertThat(page.items.single().media).isEmpty()
  }

  @Test
  fun `exclusion and page reach the port, and the page reports what was served`() {
    val find = FakeFindTaxonPort().apply { (1L..8L).forEach { seed(taxon(it)) } }

    val page = run(SearchTaxaQuery("papaver", setOf(2L, 4L), PageQuery(page = 1, size = 5)), find).getOrNull()!!.result

    assertThat(find.searches.single().excludedIds).isEqualTo(setOf(2L, 4L))
    assertThat(page.items.map { it.id }).containsExactly(8L)
    assertThat(page.page).isEqualTo(1)
    assertThat(page.size).isEqualTo(5)
    assertThat(page.totalElements).isEqualTo(6L)
    assertThat(page.totalPages).isEqualTo(2)
  }
}
