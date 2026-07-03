package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class GbifReferenceTest {

  @Test
  fun `usageKey must be positive`() {
    val result = either { GbifReference.of(usageKey = -1L) }
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `builds successfully with a positive usageKey and no optional keys`() {
    val result = either { GbifReference.of(usageKey = 3170048L) }
    assertThat(result.isRight()).isTrue()
  }
}
