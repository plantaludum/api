package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class RegisteredTaxonTest {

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
}
