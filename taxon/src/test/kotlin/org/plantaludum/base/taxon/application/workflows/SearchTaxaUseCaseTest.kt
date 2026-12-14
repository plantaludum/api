package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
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
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaSearchedEvent
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

class SearchTaxaUseCaseTest {

  private class FakeTaxonMediaPort(
    private val images: Map<String, List<MediaDtoOut>> = emptyMap(),
    private val failing: Boolean = false,
  ) : TaxonMediaPort {
    val calls = mutableListOf<Pair<List<String>, Int>>()

    override suspend fun cachedImagesFor(taxonIds: List<TaxonId>, perTaxon: Int): Either<WorkflowError, Map<String, List<MediaDtoOut>>> {
      val ids = taxonIds.map { it.value }
      calls += ids to perTaxon
      return if (failing) Either.Left(ServerError("observation down")) else Either.Right(images.filterKeys { it in ids })
    }
  }

  private fun taxon(n: Int, vernacular: String? = null) =
    aTaxon("T$n", canonical = "Papaver dubium", vernacularNames = listOfNotNull(vernacular?.let { frenchName(it, preferred = true) }))

  private fun ids(range: IntRange) = range.map { "T$it" }.toSet()

  private fun media(url: String) = MediaDtoOut(url, "StillImage", "Alex (CC_BY)", "CC_BY", true)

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

    assertThat(run(SearchTaxaQuery("pavot", ids(1..10)), find).isRight()).isTrue()
    val tooMany = run(SearchTaxaQuery("pavot", ids(1..11)), find)

    assertThat(tooMany.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    assertThat(find.searches.size).isEqualTo(1)
  }

  @Test
  fun `term and exclusion errors are reported together`() {
    val error = run(SearchTaxaQuery("p", ids(1..11))).leftOrNull()!!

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
  fun `each result gets the first image of its own selection from one batch call`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)); seed(taxon(3)) }
    val media = FakeTaxonMediaPort(mapOf("T1" to listOf(media("a"), media("b")), "T3" to listOf(media("c"))))

    val page = run(SearchTaxaQuery("papaver"), find, media).getOrNull()!!.result

    assertThat(page.items.map { it.id }).containsExactly("T1", "T2", "T3")
    assertThat(page.items[0].previewMedia?.url).isEqualTo("a")
    assertThat(page.items[1].previewMedia).isNull()
    assertThat(page.items[2].previewMedia?.url).isEqualTo("c")
    assertThat(media.calls).containsExactly(listOf("T1", "T2", "T3") to 1)
  }

  @Test
  fun `a result carries both scientific names and the French name`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)) }

    val items = run(SearchTaxaQuery("papaver", language = LanguagePreference.of("fra")), find).getOrNull()!!.result.items

    assertThat(items[0].scientificName).isEqualTo("Papaver dubium")
    assertThat(items[0].scientificNameFull).isEqualTo("Papaver dubium L.")
    assertThat(items[0].vernacularName).isEqualTo("Petit coquelicot")
    assertThat(items[1].vernacularName).isNull()
  }

  @Test
  fun `a failing image lookup serves the results without images`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }

    val page = run(SearchTaxaQuery("papaver"), find, FakeTaxonMediaPort(failing = true)).getOrNull()!!.result

    assertThat(page.items.single().previewMedia).isNull()
  }

  @Test
  fun `exclusion and page reach the port, and the page reports what was served`() {
    val find = FakeFindTaxonPort().apply { (1..8).forEach { seed(taxon(it)) } }

    val page = run(SearchTaxaQuery("papaver", setOf("T2", "T4"), PageQuery(page = 1, size = 5)), find).getOrNull()!!.result

    assertThat(find.searches.single().excludedIds.map { it.value }.toSet()).isEqualTo(setOf("T2", "T4"))
    assertThat(page.items.map { it.id }).containsExactly("T8")
    assertThat(page.page).isEqualTo(1)
    assertThat(page.size).isEqualTo(5)
    assertThat(page.totalElements).isEqualTo(6L)
    assertThat(page.totalPages).isEqualTo(2)
  }
}

class SearchTaxaExclusionFormatTest {
  @Test
  fun `an excluded id that is not a taxon id is a validation error`() {
    val result = runBlocking {
      SearchTaxaUseCase(FakeFindTaxonPort(), object : TaxonMediaPort {
        override suspend fun cachedImagesFor(taxonIds: List<TaxonId>, perTaxon: Int) = Either.Right(emptyMap<String, List<MediaDtoOut>>())
      }).searchTaxa(SearchTaxaQuery("pavot", setOf("not-an-id")))
    }

    assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
  }
}
