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
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDto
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
    private val previews: Map<String, TaxonPreviewDto> = emptyMap(),
    private val failing: Boolean = false,
  ) : TaxonMediaPort {
    val calls = mutableListOf<Pair<List<String>, String>>()

    override suspend fun searchPreviews(taxonIds: List<TaxonId>, requesterKey: String): Either<WorkflowError, Map<String, TaxonPreviewDto>> {
      val ids = taxonIds.map { it.value }
      calls += ids to requesterKey
      return if (failing) Either.Left(ServerError("observation down")) else Either.Right(previews.filterKeys { it in ids })
    }
  }

  private fun taxon(n: Int, vernacular: String? = null) =
    aTaxon("T$n", canonical = "Papaver dubium", vernacularNames = listOfNotNull(vernacular?.let { frenchName(it, preferred = true) }))

  private fun ids(range: IntRange) = range.map { "T$it" }.toSet()

  private fun ready(url: String) =
    TaxonPreviewDto(ObservationsAvailability.READY, MediaDtoOut(url, "StillImage", "Alex (CC_BY)", "CC_BY", true))

  private val pending = TaxonPreviewDto(ObservationsAvailability.PENDING, null)

  private fun query(
    term: String,
    excluded: Set<String> = emptySet(),
    page: PageQuery = PageQuery(),
    language: LanguagePreference = LanguagePreference.DEFAULT,
    includePreview: Boolean = true,
  ) = SearchTaxaQuery(term, "alice", excluded, page, language, includePreview)

  private fun run(
    query: SearchTaxaQuery,
    find: FakeFindTaxonPort = FakeFindTaxonPort(),
    media: FakeTaxonMediaPort = FakeTaxonMediaPort(),
  ): Either<ApplicationError, TaxaSearchedEvent> = runBlocking { SearchTaxaUseCase(find, media).searchTaxa(query) }

  @Test
  fun `a blank or one-character term is a validation error and searches nothing`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }

    listOf("", "   ", " p ").forEach { term ->
      val result = run(query(term), find)
      assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    }
    assertThat(find.searches).isEmpty()
  }

  @Test
  fun `the term is trimmed before searching`() {
    val find = FakeFindTaxonPort()

    run(query("  pavot  "), find)

    assertThat(find.searches.single().term.value).isEqualTo("pavot")
  }

  @Test
  fun `ten excluded taxa are accepted, eleven are a validation error`() {
    val find = FakeFindTaxonPort()

    assertThat(run(query("pavot", ids(1..10)), find).isRight()).isTrue()
    val tooMany = run(query("pavot", ids(1..11)), find)

    assertThat(tooMany.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
    assertThat(find.searches.size).isEqualTo(1)
  }

  @Test
  fun `term and exclusion errors are reported together`() {
    val error = run(query("p", ids(1..11))).leftOrNull()!!

    assertThat(error.message.contains("at least 2")).isTrue()
    assertThat(error.message.contains("At most 10")).isTrue()
  }

  @Test
  fun `an empty page is still asked, so that the previous search gives way`() {
    val media = FakeTaxonMediaPort()

    val page = run(query("pavot"), media = media).getOrNull()!!.result

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(0L)
    assertThat(media.calls).containsExactly(emptyList<String>() to "alice")
  }

  @Test
  fun `each result gets its preview status and image from one batch call`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)); seed(taxon(3)) }
    val media = FakeTaxonMediaPort(mapOf("T1" to ready("a"), "T2" to pending))

    val page = run(query("papaver"), find, media).getOrNull()!!.result

    assertThat(page.items.map { it.id }).containsExactly("T1", "T2", "T3")
    assertThat(page.items.map { it.previewStatus }).containsExactly(
      ObservationsAvailability.READY, ObservationsAvailability.PENDING, ObservationsAvailability.UNAVAILABLE,
    )
    assertThat(page.items.map { it.previewMedia?.url }).containsExactly("a", null, null)
    assertThat(media.calls).containsExactly(listOf("T1", "T2", "T3") to "alice")
  }

  @Test
  fun `without previews the port is not called`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }
    val media = FakeTaxonMediaPort(mapOf("T1" to ready("a")))

    val item = run(query("papaver", includePreview = false), find, media).getOrNull()!!.result.items.single()

    assertThat(media.calls).isEmpty()
    assertThat(item.previewStatus).isEqualTo(ObservationsAvailability.UNAVAILABLE)
    assertThat(item.previewMedia).isNull()
  }

  @Test
  fun `the language of the query reaches the search and the names`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")) }

    val items = run(query("papaver", language = LanguagePreference.of("fra")), find).getOrNull()!!.result.items

    assertThat(find.searches.single().language).isEqualTo(LanguagePreference.of("fra"))
    assertThat(items.single().vernacularName).isEqualTo("Petit coquelicot")
  }

  @Test
  fun `a result carries both scientific names and the French name`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1, "Petit coquelicot")); seed(taxon(2)) }

    val items = run(query("papaver", language = LanguagePreference.of("fra")), find).getOrNull()!!.result.items

    assertThat(items[0].scientificName).isEqualTo("Papaver dubium")
    assertThat(items[0].scientificNameFull).isEqualTo("Papaver dubium L.")
    assertThat(items[0].vernacularName).isEqualTo("Petit coquelicot")
    assertThat(items[1].vernacularName).isNull()
  }

  @Test
  fun `a failing image lookup serves the results without images`() {
    val find = FakeFindTaxonPort().apply { seed(taxon(1)) }

    val page = run(query("papaver"), find, FakeTaxonMediaPort(failing = true)).getOrNull()!!.result

    assertThat(page.items.single().previewMedia).isNull()
    assertThat(page.items.single().previewStatus).isEqualTo(ObservationsAvailability.UNAVAILABLE)
  }

  @Test
  fun `exclusion and page reach the port, and the page reports what was served`() {
    val find = FakeFindTaxonPort().apply { (1..8).forEach { seed(taxon(it)) } }

    val page = run(query("papaver", setOf("T2", "T4"), PageQuery(page = 1, size = 5)), find).getOrNull()!!.result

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
        override suspend fun searchPreviews(taxonIds: List<TaxonId>, requesterKey: String) =
          Either.Right(emptyMap<String, TaxonPreviewDto>())
      }).searchTaxa(SearchTaxaQuery("pavot", "alice", setOf("not-an-id")))
    }

    assertThat(result.leftOrNull()).isNotNull().isInstanceOf(ValidationApplicationError::class)
  }
}
