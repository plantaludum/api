package org.plantaludum.base.observation.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class GbifReferenceTest {

  @Test
  fun `gbifId must be positive`() {
    val result = either { GbifReference.of(gbifId = -1L) }
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `builds successfully with a positive gbifId and no dataset key`() {
    val result = either { GbifReference.of(gbifId = 1234L) }
    assertThat(result.isRight()).isTrue()
  }
}
