package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class VernacularNameTest {

  @Test
  fun `builds a French vernacular name with its preferred flag`() {
    val result = either { VernacularName.of("Coquelicot", preferred = true) }

    assertThat(result.isRight()).isTrue()
    val name = result.getOrNull()!!
    assertThat(name.name.value).isEqualTo("Coquelicot")
    assertThat(name.language).isEqualTo(VernacularName.FRENCH)
    assertThat(name.preferred).isTrue()
  }

  @Test
  fun `defaults to French and not preferred`() {
    val name = either { VernacularName.of("Coquelicot") }.getOrNull()!!

    assertThat(name.language).isEqualTo("fra")
    assertThat(name.preferred).isEqualTo(false)
  }

  @Test
  fun `rejects a blank name`() {
    val result = either { VernacularName.of("   ") }

    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `rejects an empty name`() {
    val result = either { VernacularName.of("") }

    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `rejects a blank language`() {
    val result = either { VernacularName.of("Coquelicot", language = " ") }

    assertThat(result.isLeft()).isTrue()
  }
}
