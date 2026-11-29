package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class RegisteredTaxonTest {

  private fun newName(name: String, language: String = VernacularName.FRENCH, preferred: Boolean = false) = either {
    VernacularName.of(name, language, preferred)
  }.getOrNull()!!

  @Test
  fun `builds successfully from valid value objects`() {
    val result = either {
      RegisteredTaxon.of(
        id = 1L,
        scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
        lineage = Lineage.of(emptyList()),
        gbifReference = GbifReference.of(3170048L),
      )
    }
    assertThat(result.isRight()).isTrue()
  }

  @Test
  fun `propagates an invalid id as a validation error`() {
    val result = either {
      RegisteredTaxon.of(
        id = -1L,
        scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
        lineage = Lineage.of(emptyList()),
        gbifReference = GbifReference.of(3170048L),
      )
    }
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `defaults to no vernacular name`() {
    val taxon = either {
      RegisteredTaxon.of(
        id = 1L,
        scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
        lineage = Lineage.of(emptyList()),
        gbifReference = GbifReference.of(3170048L),
      )
    }.getOrNull()!!

    assertThat(taxon.vernacularNames).isEmpty()
    assertThat(taxon.vernacularNames.preferredFrench()).isEqualTo(null)
  }

  @Test
  fun `carries the vernacular names it was built with and picks the preferred French one`() {
    val english = newName("Common poppy", language = "eng")
    val french = newName("Coquelicot")
    val preferredFrench = newName("Grand coquelicot", preferred = true)

    val taxon = either {
      RegisteredTaxon.of(
        id = 1L,
        scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
        lineage = Lineage.of(emptyList()),
        gbifReference = GbifReference.of(3170048L),
        vernacularNames = listOf(english, french, preferredFrench),
      )
    }.getOrNull()!!

    assertThat(taxon.vernacularNames).containsExactly(english, preferredFrench)
    assertThat(taxon.vernacularNames.preferredFrench()?.name?.value).isEqualTo("Grand coquelicot")
  }

  @Test
  fun `keeps only the first name per language when none is flagged preferred`() {
    val first = newName("Coquelicot")
    val second = newName("Pavot")

    val taxon = either {
      RegisteredTaxon.of(
        id = 1L,
        scientificName = ScientificName.of("Papaver rhoeas L.", "Papaver rhoeas", "L."),
        lineage = Lineage.of(emptyList()),
        gbifReference = GbifReference.of(3170048L),
        vernacularNames = listOf(first, second),
      )
    }.getOrNull()!!

    assertThat(taxon.vernacularNames).containsExactly(first)
  }
}
