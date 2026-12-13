package org.plantaludum.base.taxon.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.TaxonId

class TaxonIdTest {

  private fun parse(value: String) = either { TaxonId.of(value) }

  @Test
  fun `accepts Catalogue of Life ids`() {
    listOf("P", "3W7ZK", "CS5HF", "4QHKG-2", "0123456789ABCDEFGHIJKLMNOPQRSTUV").forEach { id ->
      assertThat(parse(id).getOrNull()?.value).isEqualTo(id)
    }
  }

  @Test
  fun `refuses an empty, too long or out-of-alphabet id`() {
    listOf("", " ", "3w7zk", "a_b", "3W7ZK ", "0123456789ABCDEFGHIJKLMNOPQRSTUVW").forEach { id ->
      assertThat(parse(id).isLeft()).isTrue()
    }
  }

  @Test
  fun `two ids with the same value are equal`() {
    assertThat(parse("3W7ZK").getOrNull()).isEqualTo(parse("3W7ZK").getOrNull())
  }
}
