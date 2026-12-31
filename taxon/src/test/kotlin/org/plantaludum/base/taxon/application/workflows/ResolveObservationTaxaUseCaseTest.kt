package org.plantaludum.base.taxon.application.workflows

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery

class ResolveObservationTaxaUseCaseTest {

  private val find = FakeFindTaxonPort().apply {
    seed(aTaxon("G", canonical = "Papaver", rank = "genus"))
    seed(aTaxon("S", canonical = "Papaver rhoeas", parentId = "G"))
    seed(aTaxon("V", canonical = "Papaver rhoeas var. strigosum", rank = "variety", parentId = "S"))
    seed(aTaxon("F", canonical = "Papaver rhoeas f. alba", rank = "form", parentId = "V"))
    seed(aTaxon("O", canonical = "Papaver orphan subsp. x", rank = "subspecies", parentId = "G"))
  }

  @Test
  fun `maps each known taxon to its species and leaves unknown ids out`() {
    val event = runBlocking {
      ResolveObservationTaxaUseCase(find).execute(ResolveObservationTaxaQuery(listOf("S", "V", "F", "G", "O", "ZZZ", "bad id")))
    }.getOrNull()!!

    assertThat(event.speciesByTaxon).isEqualTo(
      mapOf("S" to "S", "V" to "S", "F" to "S", "G" to null, "O" to null),
    )
  }
}

class FindTaxaByCanonicalNamesUseCaseTest {

  @Test
  fun `every requested name is a key, with the accepted species of that name`() {
    val find = FakeFindTaxonPort().apply {
      seed(aTaxon("A1", canonical = "Bellis perennis"))
      seed(aTaxon("D1", canonical = "Dup name"))
      seed(aTaxon("D2", canonical = "Dup name"))
      seed(aTaxon("G1", canonical = "Bellis", rank = "genus"))
    }

    val byName = runBlocking {
      FindTaxaByCanonicalNamesUseCase(find).execute(GetTaxaByCanonicalNamesQuery(listOf("Bellis perennis", "Dup name", "Bellis", "Nope")))
    }.getOrNull()!!.byName

    assertThat(byName.mapValues { (_, taxa) -> taxa.map { it.id } }).isEqualTo(
      mapOf("Bellis perennis" to listOf("A1"), "Dup name" to listOf("D1", "D2"), "Bellis" to emptyList(), "Nope" to emptyList()),
    )
  }

  @Test
  fun `every requested name is a key, with the accepted taxa of that name at any rank`() {
    val find = FakeFindTaxonPort().apply {
      seed(aTaxon("F1", canonical = "Asteraceae", rank = "family"))
      seed(aTaxon("G1", canonical = "Bellis", rank = "genus"))
      seed(aTaxon("A1", canonical = "Bellis perennis"))
      seed(aTaxon("D1", canonical = "Dup name"))
      seed(aTaxon("D2", canonical = "Dup name", rank = "genus"))
    }

    val byName = runBlocking {
      FindTaxaByCanonicalNamesUseCase(find)
        .executeAnyRank(GetAcceptedTaxaByCanonicalNamesQuery(listOf("Asteraceae", "Bellis", "Bellis perennis", "Dup name", "Nope", "Bellis")))
    }.getOrNull()!!.byName

    assertThat(byName.mapValues { (_, taxa) -> taxa.map { it.id } }).isEqualTo(
      mapOf(
        "Asteraceae" to listOf("F1"),
        "Bellis" to listOf("G1"),
        "Bellis perennis" to listOf("A1"),
        "Dup name" to listOf("D1", "D2"),
        "Nope" to emptyList(),
      ),
    )
  }
}
